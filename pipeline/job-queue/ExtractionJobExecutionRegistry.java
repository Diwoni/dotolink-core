package com.pinpop.extractionjob.worker.queue;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * 실행 등록부. 이 Worker 프로세스가 지금 실행 중인 Job과 남은 슬롯 수의 단일 기준이다.
 *
 * <p>Poller는 여기서 얻은 여유 슬롯 수만큼만 큐에서 선점하므로, 슬롯이 곧 내부 backpressure다.
 * 같은 Job이 두 번 등록되는 것을 막고, 종료 시에는 새 등록을 닫은 뒤 진행 중인 Job이 끝나기를
 * 기다릴 수 있게 한다. 프로세스가 죽으면 등록부는 사라지고, 복구는 DB의 lease 만료가 맡는다.
 */
public final class ExtractionJobExecutionRegistry {

    private final int slots;
    private final LongSupplier nanoTime;
    private final Map<UUID, Long> running = new HashMap<>();
    private boolean accepting = true;
    private int peak;
    private long started;
    private long finished;

    public ExtractionJobExecutionRegistry(int slots) {
        this(slots, System::nanoTime);
    }

    ExtractionJobExecutionRegistry(int slots, LongSupplier nanoTime) {
        if (slots < 1 || slots > 32) throw new IllegalArgumentException("queue slots must be 1..32");
        this.slots = slots;
        this.nanoTime = java.util.Objects.requireNonNull(nanoTime);
    }

    public int slots() { return slots; }

    /** 지금 새로 선점해도 되는 Job 수. 종료 중이면 0이다. */
    public synchronized int freeSlots() {
        return accepting ? slots - running.size() : 0;
    }

    /** 슬롯 하나를 이 Job에 배정한다. 슬롯이 없거나, 이미 실행 중이거나, 종료 중이면 false. */
    public synchronized boolean register(UUID jobId) {
        java.util.Objects.requireNonNull(jobId, "jobId");
        if (!accepting || running.size() >= slots || running.containsKey(jobId)) return false;
        running.put(jobId, nanoTime.getAsLong());
        started++;
        peak = Math.max(peak, running.size());
        return true;
    }

    /** 실행이 끝난 Job의 슬롯을 반납하고, 슬롯을 기다리는 Poller를 깨운다. */
    public synchronized void release(UUID jobId) {
        if (running.remove(jobId) != null) {
            finished++;
            notifyAll();
        }
    }

    public synchronized boolean contains(UUID jobId) { return running.containsKey(jobId); }

    /** 여유 슬롯이 생기거나 시간이 다 될 때까지 기다린다. 여유가 있으면 true. */
    public synchronized boolean awaitFreeSlot(long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (accepting && running.size() >= slots) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) return false;
            wait(left);
        }
        return accepting;
    }

    /** 새 등록을 닫는다. 이미 실행 중인 Job은 그대로 끝까지 간다. */
    public synchronized void freeze() {
        accepting = false;
        notifyAll();
    }

    /** 다시 시작할 때 등록을 연다. 이전 실행이 남아 있으면 열지 않는다. */
    public synchronized void open() {
        if (!running.isEmpty()) throw new IllegalStateException("previous extraction runs have not drained");
        accepting = true;
    }

    /** 실행 중인 Job이 모두 끝날 때까지 기다린다. 다 끝났으면 true. */
    public synchronized boolean awaitDrained(long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (!running.isEmpty()) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) return false;
            wait(left);
        }
        return true;
    }

    public synchronized Snapshot snapshot() {
        long now = nanoTime.getAsLong();
        long oldest = running.values().stream().mapToLong(start -> now - start).max().orElse(0);
        return new Snapshot(slots, running.size(), peak, started, finished, oldest, accepting);
    }

    public record Snapshot(int slots, int running, int peakRunning, long started, long finished,
            long oldestRunningNanos, boolean accepting) { }
}
