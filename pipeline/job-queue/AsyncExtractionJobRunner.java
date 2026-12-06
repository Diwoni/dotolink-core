package com.pinpop.extractionjob.worker.queue;

import com.pinpop.extractionjob.application.port.in.ExtractionJobTraceContext;
import com.pinpop.extractionjob.application.port.in.RunExtractionJobUseCase;
import com.pinpop.extractionjob.application.port.in.RunExtractionJobUseCase.Outcome;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 비동기 Job 실행기. Job을 받으면 {@link CompletionStage}를 바로 돌려주고, 실제 파이프라인은
 * 전용 실행 스레드에서 돈다. 호출한 쪽(Poller)은 기다리지 않고 다음 Job을 선점한다.
 *
 * <p>파이프라인 내부(수집 → 모델 → 장소 검색)는 기존 동기 코드 그대로다. 내부에 {@code synchronized}
 * 구간에서 대기하는 코드가 있어 가상 스레드는 carrier를 붙잡을 수 있으므로, 슬롯 수만큼의 platform
 * 스레드를 쓴다. 슬롯은 최대 32개라 스레드 비용은 무시할 수 있다.
 */
public final class AsyncExtractionJobRunner implements AutoCloseable {

    private final RunExtractionJobUseCase jobs;
    private final ExtractionJobTraceContext traces;
    private final ExecutorService executor;

    public AsyncExtractionJobRunner(RunExtractionJobUseCase jobs, ExtractionJobTraceContext traces, int slots) {
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.traces = Objects.requireNonNull(traces, "traces");
        if (slots < 1 || slots > 32) throw new IllegalArgumentException("queue slots must be 1..32");
        var sequence = new AtomicInteger();
        this.executor = Executors.newFixedThreadPool(slots, task -> {
            Thread thread = new Thread(task, "pinpop-extraction-job-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * 실행을 예약하고 즉시 반환한다. 반환된 stage는 Job이 끝났을 때의 처분으로 완료된다.
     * 예외로 끝난 실행은 예외 완료가 아니라 {@link Outcome#NACK_REQUEUE}로 돌려 재시도 대상으로 둔다.
     */
    public CompletionStage<Outcome> submit(UUID jobId, String traceparent) {
        Objects.requireNonNull(jobId, "jobId");
        var result = new CompletableFuture<Outcome>();
        try {
            executor.execute(() -> {
                Outcome outcome = Outcome.NACK_REQUEUE;
                try (var scope = ExtractionJobTraceContext.consumer(traces, traceparent)) {
                    outcome = Objects.requireNonNullElse(jobs.run(jobId), Outcome.NACK_REQUEUE);
                }
                catch (RuntimeException unavailable) {
                    outcome = Outcome.NACK_REQUEUE;
                }
                finally {
                    result.complete(outcome);
                }
            });
        }
        catch (RejectedExecutionException closed) {
            result.complete(Outcome.NACK_REQUEUE);
        }
        return result;
    }

    /** 새 실행을 받지 않고, 진행 중인 실행이 끝나기를 주어진 시간만큼 기다린다. */
    public boolean shutdown(long timeoutMillis) throws InterruptedException {
        executor.shutdown();
        return executor.awaitTermination(timeoutMillis, TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
