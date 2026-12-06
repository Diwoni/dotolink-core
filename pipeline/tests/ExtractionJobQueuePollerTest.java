package com.pinpop.extractionjob.worker.queue;

import static org.assertj.core.api.Assertions.assertThat;

import com.pinpop.extractionjob.application.port.in.ExtractionJobTraceContext;
import com.pinpop.extractionjob.application.port.in.RunExtractionJobUseCase;
import com.pinpop.extractionjob.application.port.in.RunExtractionJobUseCase.Outcome;
import com.pinpop.extractionjob.application.port.out.ExtractionJobOutboxStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ExtractionJobQueuePollerTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC);

    /** 메모리 큐: claim은 요청한 수만큼만 꺼내고, 각 행의 마지막 처리를 기록한다. */
    private static final class FakeQueue implements ExtractionJobOutboxStore {
        final Deque<Lease> pending = new ArrayDeque<>();
        final List<Integer> claimLimits = new ArrayList<>();
        final Map<UUID, String> settled = new ConcurrentHashMap<>();
        final Map<UUID, Instant> retryAt = new ConcurrentHashMap<>();
        final List<UUID> held = new ArrayList<>();
        boolean publishable = true;
        boolean holdable = true;

        Lease add() {
            Lease lease = new Lease(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1);
            pending.add(lease);
            return lease;
        }
        @Override public synchronized List<Lease> claim(int limit) {
            claimLimits.add(limit);
            List<Lease> taken = new ArrayList<>();
            while (taken.size() < limit && !pending.isEmpty()) taken.add(pending.poll());
            return taken;
        }
        @Override public boolean canPublish(Lease lease, Duration requiredRemaining) { return publishable; }
        @Override public void published(Lease lease) { settled.put(lease.jobId(), "published"); }
        @Override public void retry(Lease lease, Instant dueAt) { settled.put(lease.jobId(), "retry"); retryAt.put(lease.jobId(), dueAt); }
        @Override public synchronized boolean hold(Lease lease, Duration duration) { held.add(lease.jobId()); return holdable; }
    }

    private static com.pinpop.extractionjob.application.service.ExtractionJobQueueDispatchService dispatch(FakeQueue queue) {
        return new com.pinpop.extractionjob.application.service.ExtractionJobQueueDispatchService(queue, CLOCK);
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) throw new AssertionError("condition not reached");
            Thread.sleep(5);
        }
    }

    @Test
    void claimsOnlyFreeSlotsAndRefillsWhenAJobFinishes() throws Exception {
        var queue = new FakeQueue();
        for (int i = 0; i < 5; i++) queue.add();
        var release = new CountDownLatch(1);
        var active = new AtomicInteger();
        var peak = new AtomicInteger();
        RunExtractionJobUseCase jobs = jobId -> {
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            try { release.await(5, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            active.decrementAndGet();
            return Outcome.ACK;
        };
        var registry = new ExtractionJobExecutionRegistry(2);
        try (var runner = new AsyncExtractionJobRunner(jobs, ExtractionJobTraceContext.none(), 2)) {
            var poller = new ExtractionJobQueuePoller(dispatch(queue), runner, registry, millis -> Thread.sleep(1));
            poller.start();
            await(() -> active.get() == 2);
            // 슬롯 2개가 다 찼으므로 3번째 Job은 큐에 남는다(backpressure).
            assertThat(queue.claimLimits.get(0)).isEqualTo(2);
            assertThat(queue.pending).hasSize(3);
            assertThat(registry.freeSlots()).isZero();
            release.countDown();
            await(() -> queue.settled.size() == 5);
            poller.stop();
            assertThat(peak.get()).isEqualTo(2);
            assertThat(queue.settled.values()).containsOnly("published");
            assertThat(queue.held).hasSize(5);
            await(() -> registry.snapshot().running() == 0);
            assertThat(registry.snapshot().finished()).isEqualTo(5);
        }
    }

    @Test
    void requeuedOutcomeSchedulesRetryAndFreesTheSlot() throws Exception {
        var queue = new FakeQueue();
        var lease = queue.add();
        var registry = new ExtractionJobExecutionRegistry(1);
        try (var runner = new AsyncExtractionJobRunner(jobId -> Outcome.NACK_REQUEUE, ExtractionJobTraceContext.none(), 1)) {
            var poller = new ExtractionJobQueuePoller(dispatch(queue), runner, registry, millis -> Thread.sleep(1));
            poller.start();
            await(() -> queue.settled.containsKey(lease.jobId()));
            poller.stop();
            assertThat(queue.settled.get(lease.jobId())).isEqualTo("retry");
            assertThat(queue.retryAt.get(lease.jobId())).isEqualTo(CLOCK.instant().plusSeconds(5));
            await(() -> registry.freeSlots() == 1);
        }
    }

    @Test
    void failingPipelineIsRetriedInsteadOfLosingTheJob() throws Exception {
        var queue = new FakeQueue();
        var lease = queue.add();
        var registry = new ExtractionJobExecutionRegistry(1);
        RunExtractionJobUseCase failing = jobId -> { throw new IllegalStateException("boom"); };
        try (var runner = new AsyncExtractionJobRunner(failing, ExtractionJobTraceContext.none(), 1)) {
            var poller = new ExtractionJobQueuePoller(dispatch(queue), runner, registry, millis -> Thread.sleep(1));
            poller.start();
            await(() -> queue.settled.containsKey(lease.jobId()));
            poller.stop();
            assertThat(queue.settled.get(lease.jobId())).isEqualTo("retry");
            await(() -> registry.freeSlots() == 1);
        }
    }

    @Test
    void ineligibleOrUnheldRowsNeverReachTheRunner() throws Exception {
        var ran = new AtomicInteger();
        RunExtractionJobUseCase jobs = jobId -> { ran.incrementAndGet(); return Outcome.ACK; };
        var registry = new ExtractionJobExecutionRegistry(2);
        try (var runner = new AsyncExtractionJobRunner(jobs, ExtractionJobTraceContext.none(), 2)) {
            var expired = new FakeQueue();
            expired.publishable = false;
            var stale = expired.add();
            var poller = new ExtractionJobQueuePoller(dispatch(expired), runner, registry, millis -> Thread.sleep(1));
            poller.start();
            await(() -> expired.settled.containsKey(stale.jobId()));
            poller.stop();
            assertThat(expired.settled.get(stale.jobId())).isEqualTo("retry");

            var lost = new FakeQueue();
            lost.holdable = false;
            var taken = lost.add();
            var second = new ExtractionJobQueuePoller(dispatch(lost), runner, registry, millis -> Thread.sleep(1));
            second.start();
            await(() -> lost.held.contains(taken.jobId()));
            second.stop();
            await(() -> registry.freeSlots() == 2);
            assertThat(ran.get()).isZero();
        }
    }

    @Test
    void registryRejectsDuplicatesAndStopsAcceptingWhenFrozen() throws Exception {
        var registry = new ExtractionJobExecutionRegistry(2);
        UUID job = UUID.randomUUID();
        assertThat(registry.register(job)).isTrue();
        assertThat(registry.register(job)).isFalse();
        assertThat(registry.register(UUID.randomUUID())).isTrue();
        assertThat(registry.register(UUID.randomUUID())).isFalse();
        assertThat(registry.awaitFreeSlot(10)).isFalse();
        registry.freeze();
        assertThat(registry.freeSlots()).isZero();
        assertThat(registry.awaitDrained(10)).isFalse();
        registry.release(job);
        assertThat(registry.register(UUID.randomUUID())).isFalse();
    }
}
