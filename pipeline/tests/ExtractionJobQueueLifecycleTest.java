package com.pinpop.extractionjob.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import com.pinpop.extractionjob.application.port.in.ExtractionJobTraceContext;
import com.pinpop.extractionjob.application.port.in.RunExtractionJobUseCase;
import com.pinpop.extractionjob.application.port.in.RunExtractionJobUseCase.Outcome;
import com.pinpop.extractionjob.application.port.out.ExtractionJobOutboxStore;
import com.pinpop.extractionjob.application.service.ExtractionJobQueueDispatchService;
import com.pinpop.extractionjob.worker.queue.AsyncExtractionJobRunner;
import com.pinpop.extractionjob.worker.queue.ExtractionJobExecutionRegistry;
import com.pinpop.extractionjob.worker.queue.ExtractionJobQueuePoller;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * SIGTERM drain. 종료 Coordinator는 예산(운영 110초)만큼만 이 lifecycle의 종료 알림을 기다리고, 그 뒤에는
 * 컨텍스트를 닫는다(DB 풀 종료). 그래서 예산 안에 끝나지 않은 Job도 알림 전에 결과를 기록해야 한다.
 * 시간은 운영 값을 줄여 쓴다: 예산 1.5초, 그 끝 0.5초가 기록 몫.
 */
class ExtractionJobQueueLifecycleTest {

    private static final long BUDGET_MILLIS = 1_500;
    private static final long RECORD_MILLIS = 500;
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T00:00:00Z"), ZoneOffset.UTC);

    private static final class FakeQueue implements ExtractionJobOutboxStore {
        final Deque<Lease> pending = new ArrayDeque<>();
        final Map<UUID, String> settled = new ConcurrentHashMap<>();
        Lease add() {
            Lease lease = new Lease(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1);
            synchronized (this) { pending.add(lease); }
            return lease;
        }
        @Override public synchronized List<Lease> claim(int limit) {
            List<Lease> taken = new ArrayList<>();
            while (taken.size() < limit && !pending.isEmpty()) taken.add(pending.poll());
            return taken;
        }
        @Override public boolean canPublish(Lease lease, Duration requiredRemaining) { return true; }
        @Override public void published(Lease lease) { settled.put(lease.jobId(), "published"); }
        @Override public void retry(Lease lease, Instant dueAt) { settled.put(lease.jobId(), "retry"); }
        @Override public boolean hold(Lease lease, Duration duration) { return true; }
    }

    /**
     * 업체 호출 하나에 걸린 Job. 실제 Worker처럼 실행 등록(admission)을 쥐고, 호출이 끝나거나 interrupt되면
     * 그때의 취소 판정에 따라 결과를 기록한다: 취소면 결과 불명(UNKNOWN), 아니면 정상 완료(DONE).
     */
    private static final class ProviderBoundJob implements RunExtractionJobUseCase {
        final DrainingWorkerRunAdmission admission;
        final long providerMillis;
        boolean ignoresInterrupt;
        final CountDownLatch entered = new CountDownLatch(1);
        final Map<UUID, String> recorded = new ConcurrentHashMap<>();
        ProviderBoundJob(DrainingWorkerRunAdmission admission, long providerMillis) {
            this.admission = admission;
            this.providerMillis = providerMillis;
        }
        @Override public Outcome run(UUID jobId) {
            var run = admission.register();
            try {
                run.enterClaim();
                entered.countDown();
                long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(providerMillis);
                while (System.nanoTime() < until) {
                    try { Thread.sleep(Math.max(1, TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime()))); }
                    catch (InterruptedException interrupted) {
                        if (!ignoresInterrupt) { Thread.currentThread().interrupt(); break; }
                    }
                }
                recorded.put(jobId, run.cancelled() ? "UNKNOWN" : "DONE");
                return Outcome.ACK;
            }
            finally { run.close(); }
        }
    }

    private record Stack(FakeQueue queue, ExtractionJobExecutionRegistry registry, AsyncExtractionJobRunner runner,
            ExtractionJobQueueLifecycle lifecycle) { }

    private static Stack stack(RunExtractionJobUseCase jobs, DrainingWorkerRunAdmission admission) {
        var queue = new FakeQueue();
        var registry = new ExtractionJobExecutionRegistry(1);
        var runner = new AsyncExtractionJobRunner(jobs, ExtractionJobTraceContext.none(), 1);
        var poller = new ExtractionJobQueuePoller(new ExtractionJobQueueDispatchService(queue, CLOCK), runner, registry);
        return new Stack(queue, registry, runner,
                new ExtractionJobQueueLifecycle(poller, registry, runner, admission, BUDGET_MILLIS, RECORD_MILLIS));
    }

    @Test
    void jobStillRunningWhenTheBudgetEndsRecordsResultUnknownBeforeShutdownIsReported() throws Exception {
        var admission = new DrainingWorkerRunAdmission(1);
        var job = new ProviderBoundJob(admission, 60_000);
        var stack = stack(job, admission);
        try {
            stack.lifecycle().start();
            var lease = stack.queue().add();
            assertThat(job.entered.await(5, TimeUnit.SECONDS)).isTrue();

            var reported = new CompletableFuture<Void>();
            long signal = System.nanoTime();
            stack.lifecycle().stop(() -> reported.complete(null));
            // The coordinator waits only for the budget; after that the context (DB pool) closes.
            reported.get(BUDGET_MILLIS, TimeUnit.MILLISECONDS);
            long reportedAfter = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - signal);

            // By the time shutdown is reported the job has recorded "result unknown" itself and its
            // queue row is settled: nothing is left for the lease watchdog of another worker.
            assertThat(job.recorded).containsEntry(lease.jobId(), "UNKNOWN");
            assertThat(stack.queue().settled).containsKey(lease.jobId());
            assertThat(stack.registry().snapshot().running()).isZero();
            // The cut happens where the record share begins, not earlier.
            assertThat(reportedAfter).isGreaterThanOrEqualTo(BUDGET_MILLIS - RECORD_MILLIS);
        }
        finally { stack.runner().close(); }
    }

    @Test
    void interruptedJobReadsCancelledEvenWhenTheAdmissionClockHasNotReachedItsDeadline() throws Exception {
        // The admission deadline runs on nanoTime, the drain wait on the wall clock. Freeze the admission clock
        // so its deadline never arrives: the job must still see the cancellation the interrupt stands for.
        var admission = new DrainingWorkerRunAdmission(1, () -> 0L);
        var job = new ProviderBoundJob(admission, 60_000);
        var stack = stack(job, admission);
        try {
            stack.lifecycle().start();
            var lease = stack.queue().add();
            assertThat(job.entered.await(5, TimeUnit.SECONDS)).isTrue();

            var reported = new CompletableFuture<Void>();
            stack.lifecycle().stop(() -> reported.complete(null));
            reported.get(BUDGET_MILLIS, TimeUnit.MILLISECONDS);

            assertThat(job.recorded).containsEntry(lease.jobId(), "UNKNOWN");
        }
        finally { stack.runner().close(); }
    }

    @Test
    void shutdownIsReportedWithinTheBudgetEvenIfAJobIgnoresTheInterrupt() throws Exception {
        var admission = new DrainingWorkerRunAdmission(1);
        var job = new ProviderBoundJob(admission, 5_000);
        job.ignoresInterrupt = true;
        var stack = stack(job, admission);
        try {
            stack.lifecycle().start();
            stack.queue().add();
            assertThat(job.entered.await(5, TimeUnit.SECONDS)).isTrue();

            var reported = new CompletableFuture<Void>();
            stack.lifecycle().stop(() -> reported.complete(null));
            // The job is still running; the coordinator is not kept waiting past its budget for it.
            reported.get(BUDGET_MILLIS + 300, TimeUnit.MILLISECONDS);
            assertThat(stack.registry().snapshot().running()).isEqualTo(1);
        }
        finally { stack.runner().close(); }
    }

    @Test
    void jobThatFinishesInsideTheDrainWindowIsNotInterrupted() throws Exception {
        var admission = new DrainingWorkerRunAdmission(1);
        var job = new ProviderBoundJob(admission, 300);
        var stack = stack(job, admission);
        try {
            stack.lifecycle().start();
            var lease = stack.queue().add();
            assertThat(job.entered.await(5, TimeUnit.SECONDS)).isTrue();

            var reported = new CompletableFuture<Void>();
            long signal = System.nanoTime();
            stack.lifecycle().stop(() -> reported.complete(null));
            reported.get(BUDGET_MILLIS, TimeUnit.MILLISECONDS);

            assertThat(job.recorded).containsEntry(lease.jobId(), "DONE");
            assertThat(stack.queue().settled).containsEntry(lease.jobId(), "published");
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - signal))
                    .isLessThan(BUDGET_MILLIS - RECORD_MILLIS);
        }
        finally { stack.runner().close(); }
    }
}
