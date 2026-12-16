package com.pinpop.extractionjob.bootstrap;

import com.pinpop.extractionjob.worker.queue.AsyncExtractionJobRunner;
import com.pinpop.extractionjob.worker.queue.ExtractionJobExecutionRegistry;
import com.pinpop.extractionjob.worker.queue.ExtractionJobQueuePoller;
import java.util.concurrent.CompletableFuture;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.SmartLifecycle;

/**
 * 작업 큐 방식 Worker의 시작과 종료. 종료할 때는 선점을 멈추고 등록을 닫은 뒤, 실행 중인 Job이
 * 끝나기를 기존 브로커 방식과 같은 110초 예산 안에서 기다린다.
 *
 * <p>예산의 마지막 {@link #RECORD_MILLIS}는 기록 몫이다. 그때까지 끝나지 않은 Job은 실행 스레드를
 * interrupt해 그 자리에서 결과 불명 실패를 쓰게 하고, 그 기록과 큐 행 정리가 끝난 뒤에 종료를
 * 알린다. 예산을 다 쓰고 나서 끊으면 종료 Coordinator가 이미 포기하고 컨텍스트를 닫는 중이라,
 * interrupt된 Job의 기록이 DB 풀 종료와 경쟁해 사라지고 Job은 lease가 끝날 때까지 처리 중으로 남는다.
 */
final class ExtractionJobQueueLifecycle implements SmartLifecycle, HealthIndicator {

    private final ExtractionJobQueuePoller poller;
    private final ExtractionJobExecutionRegistry registry;
    private final AsyncExtractionJobRunner runner;
    private final DrainingWorkerRunAdmission admission;
    /** 종료 예산 전체. 종료 Coordinator의 예산과 같다. */
    private final long budgetMillis;
    /** 예산 끝에서 떼어 둔, interrupt된 Job이 결과를 기록하고 큐 행을 정리할 시간. */
    private final long recordMillis;
    private volatile boolean running;
    private CompletableFuture<Void> stopped = CompletableFuture.completedFuture(null);
    /** 측정에서 끊긴 시점부터 결과 불명 기록이 DB에 남기까지 0.1~0.7초였다. DB가 느릴 때를 위한 여유를 둔다. */
    static final long RECORD_MILLIS = 5_000;

    ExtractionJobQueueLifecycle(ExtractionJobQueuePoller poller, ExtractionJobExecutionRegistry registry,
            AsyncExtractionJobRunner runner, DrainingWorkerRunAdmission admission) {
        this(poller, registry, runner, admission, DrainingWorkerRunAdmission.DRAIN_MILLIS, RECORD_MILLIS);
    }

    ExtractionJobQueueLifecycle(ExtractionJobQueuePoller poller, ExtractionJobExecutionRegistry registry,
            AsyncExtractionJobRunner runner, DrainingWorkerRunAdmission admission, long budgetMillis, long recordMillis) {
        if (recordMillis < 0 || budgetMillis < recordMillis) throw new IllegalArgumentException("shutdown budget");
        this.budgetMillis = budgetMillis;
        this.recordMillis = recordMillis;
        this.poller = poller;
        this.registry = registry;
        this.runner = runner;
        this.admission = admission;
    }

    @Override public synchronized void start() {
        if (running) return;
        if (!stopped.isDone()) throw new IllegalStateException("extraction queue is draining");
        admission.start();
        registry.open();
        running = true;
        stopped = new CompletableFuture<>();
        poller.start();
    }

    @Override public synchronized void stop(Runnable callback) {
        if (!running) { stopped.whenComplete((v, error) -> callback.run()); return; }
        running = false;
        poller.stop();
        registry.freeze();
        long drainMillis = budgetMillis - recordMillis;
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(budgetMillis);
        // 실행 중 Job의 취소 판정(cancelled())도 같은 지점에서 켜지게 한다.
        var epoch = admission.freeze(drainMillis);
        stopped.whenComplete((v, error) -> callback.run());
        Thread drain = new Thread(() -> {
            try {
                if (!registry.awaitDrained(drainMillis)) {
                    // 컨텍스트가 아직 열려 있을 때 끊어야 interrupt된 Job이 결과 불명을 직접 기록한다.
                    // 취소 표시를 먼저 해 두어야, 깨어난 Job이 시계 차이와 상관없이 취소로 읽는다.
                    admission.cancelRunning(epoch);
                    runner.close();
                    registry.awaitDrained(remainingMillis(deadline));
                }
                runner.shutdown(Math.min(1_000, remainingMillis(deadline)));
            }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            finally {
                // drain 스레드가 interrupt되어 일찍 빠져나온 경우에도 취소 표시가 interrupt보다 먼저다.
                admission.cancelRunning(epoch);
                runner.close();
                admission.shutdownComplete(epoch);
                stopped.complete(null);
            }
        }, "pinpop-extraction-queue-drain");
        drain.setDaemon(true);
        drain.start();
    }

    private static long remainingMillis(long deadline) {
        return Math.max(0, java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
    }

    @Override public void stop() { stop(() -> { }); }
    @Override public boolean isRunning() { return running; }
    @Override public int getPhase() { return Integer.MAX_VALUE; }

    @Override public Health health() {
        var snapshot = registry.snapshot();
        var health = running && poller.healthy() ? Health.up() : Health.down();
        return health.withDetail("slots", snapshot.slots()).withDetail("running", snapshot.running()).build();
    }
}
