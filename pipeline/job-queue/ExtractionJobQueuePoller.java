package com.pinpop.extractionjob.worker.queue;

import com.pinpop.extractionjob.application.port.in.RunExtractionJobUseCase.Outcome;
import com.pinpop.extractionjob.application.port.in.DispatchQueuedExtractionJobsUseCase;
import com.pinpop.extractionjob.application.port.in.DispatchQueuedExtractionJobsUseCase.Queued;
import java.util.List;
import java.util.Objects;

/**
 * PostgreSQL 작업 큐 Poller. 브로커를 거치지 않고, 실행 등록부의 여유 슬롯 수만큼만 큐에서 선점해
 * 비동기 실행기에 넘긴다.
 *
 * <ul>
 * <li>슬롯이 다 차면 선점하지 않는다. 슬롯이 곧 내부 backpressure다.</li>
 * <li>일이 있으면 쉬지 않고 다음 선점으로 가고, 큐가 비면 대기 시간을 점점 늘린다(가변 폴링).</li>
 * <li>실행이 끝나면 완료 콜백에서 큐 행을 정리하고 슬롯을 반납한다.</li>
 * </ul>
 * 선점 조건, lease 연장, 재시도 시각은 {@link DispatchQueuedExtractionJobsUseCase}가 정한다.
 */
public final class ExtractionJobQueuePoller {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ExtractionJobQueuePoller.class);

    static final long[] IDLE_BACKOFF_MILLIS = { 100, 250, 500, 1_000 };
    static final long FULL_WAIT_MILLIS = 1_000;
    static final long FAILURE_PAUSE_MILLIS = 1_000;

    private final DispatchQueuedExtractionJobsUseCase queue;
    private final AsyncExtractionJobRunner runner;
    private final ExtractionJobExecutionRegistry registry;
    private final Sleeper sleeper;
    private volatile boolean running;
    private volatile boolean healthy;
    private boolean reported;
    private Thread thread;

    public ExtractionJobQueuePoller(DispatchQueuedExtractionJobsUseCase queue, AsyncExtractionJobRunner runner,
            ExtractionJobExecutionRegistry registry) {
        this(queue, runner, registry, Thread::sleep);
    }

    ExtractionJobQueuePoller(DispatchQueuedExtractionJobsUseCase queue, AsyncExtractionJobRunner runner,
            ExtractionJobExecutionRegistry registry, Sleeper sleeper) {
        this.queue = Objects.requireNonNull(queue, "queue");
        this.runner = Objects.requireNonNull(runner, "runner");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        thread = new Thread(this::loop, "pinpop-extraction-queue-poller");
        thread.setDaemon(true);
        thread.start();
    }

    /** 더 선점하지 않는다. 이미 넘긴 Job은 실행기와 등록부가 끝까지 처리한다. */
    public synchronized void stop() {
        running = false;
        if (thread != null) thread.interrupt();
    }

    public boolean running() { return running; }

    /** 마지막 폴링이 DB까지 정상적으로 닿았는지. */
    public boolean healthy() { return running && healthy; }

    private void loop() {
        int idle = 0;
        while (running && !Thread.currentThread().isInterrupted()) {
            try {
                int dispatched = pollOnce();
                healthy = true;
                if (dispatched < 0) {
                    registry.awaitFreeSlot(FULL_WAIT_MILLIS);
                }
                else if (dispatched == 0) {
                    sleeper.sleep(IDLE_BACKOFF_MILLIS[Math.min(idle, IDLE_BACKOFF_MILLIS.length - 1)]);
                    idle++;
                }
                else {
                    idle = 0;
                }
            }
            catch (InterruptedException stopping) {
                Thread.currentThread().interrupt();
            }
            catch (RuntimeException unavailable) {
                // DB를 못 쓰는 동안에는 선점하지 않는다. 상태가 바뀔 때만, 예외 종류만 남긴다(행 데이터는 남기지 않는다).
                if (healthy || !reported) {
                    reported = true;
                    StringBuilder causes = new StringBuilder();
                    for (Throwable cause = unavailable; cause != null && causes.length() < 400; cause = cause.getCause()) {
                        causes.append(cause.getClass().getName()).append(' ');
                    }
                    LOG.warn("extraction_queue event=POLL_FAILED causes={}", causes.toString().trim());
                }
                healthy = false;
                try { sleeper.sleep(FAILURE_PAUSE_MILLIS); }
                catch (InterruptedException stopping) { Thread.currentThread().interrupt(); }
            }
        }
    }

    /**
     * 한 번 폴링한다.
     *
     * @return 실행기에 넘긴 Job 수. 여유 슬롯이 없어 선점하지 않았으면 -1.
     */
    int pollOnce() {
        int free = registry.freeSlots();
        if (free <= 0) return -1;
        List<Queued> claimed = queue.claim(free);
        int dispatched = 0;
        for (Queued job : claimed) {
            if (dispatch(job)) dispatched++;
        }
        return dispatched;
    }

    private boolean dispatch(Queued job) {
        if (!running || !registry.register(job.jobId())) {
            // 종료 중이거나, 같은 Job이 이미 실행 중이거나, 그 사이 슬롯이 찼다. 행은 놓아 주고 나중에 다시 본다.
            queue.defer(job);
            return false;
        }
        boolean handedOff = false;
        try {
            runner.submit(job.jobId(), job.traceparent())
                    .whenComplete((outcome, failure) -> settle(job, failure == null ? outcome : Outcome.NACK_REQUEUE));
            handedOff = true;
            return true;
        }
        finally {
            if (!handedOff) registry.release(job.jobId());
        }
    }

    /** 실행이 끝난 뒤 큐 행을 정리하고 슬롯을 반납한다. 실행 스레드에서 불린다. */
    private void settle(Queued job, Outcome outcome) {
        try {
            queue.settle(job, outcome);
        }
        catch (RuntimeException unavailable) {
            // 정리에 실패한 행은 lease 만료 뒤 다시 선점되고, 그때 Job 상태로 걸러진다.
        }
        finally {
            registry.release(job.jobId());
        }
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }
}
