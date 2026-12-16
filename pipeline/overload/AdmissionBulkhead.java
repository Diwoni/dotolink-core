package com.pinpop.extractionjob.infrastructure.persistence;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * How many admission transactions one API process may run at the same time.
 *
 * <p>Every admission in every API process queues on one database advisory lock. A transaction
 * waiting for that lock holds a pooled connection, and the process has one small pool (5) that
 * session checks, reads and the readiness probe also need. Without a bound, a burst of submissions
 * turns the lock queue into an empty pool: the waiters are not the slow part, the lock holder is,
 * and it may sit in another process. This gate keeps the waiting in the JVM, where it costs a parked
 * thread rather than a connection, and gives up after a bounded wait so the caller gets a
 * retryable answer instead of a pool timeout.
 *
 * <p>Fair, so that waiters enter in arrival order. A thread interrupted while waiting gets no
 * permit and keeps its interrupt.
 */
public final class AdmissionBulkhead {

	private static final AdmissionBulkhead UNBOUNDED = new AdmissionBulkhead(null, Duration.ZERO);

	private final Semaphore permits;
	private final long waitNanos;

	private AdmissionBulkhead(Semaphore permits, Duration wait) {
		this.permits = permits;
		this.waitNanos = wait.toNanos();
	}

	/** No bound: every admission goes straight to the database (the Worker and tests). */
	public static AdmissionBulkhead unbounded() {
		return UNBOUNDED;
	}

	public static AdmissionBulkhead of(int concurrency, Duration wait) {
		if (concurrency < 1) throw new IllegalArgumentException("concurrency must be at least 1");
		Objects.requireNonNull(wait, "wait");
		if (wait.isNegative()) throw new IllegalArgumentException("wait must not be negative");
		return new AdmissionBulkhead(new Semaphore(concurrency, true), wait);
	}

	/** True when the caller may run an admission; it must then call {@link #exit()} exactly once. */
	boolean enter() {
		if (this.permits == null) return true;
		try {
			return this.permits.tryAcquire(this.waitNanos, TimeUnit.NANOSECONDS);
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	void exit() {
		if (this.permits != null) this.permits.release();
	}

	/** True while a caller is parked waiting for a permit (tests). */
	boolean hasWaiters() {
		return this.permits != null && this.permits.hasQueuedThreads();
	}

	/** Permits free right now (tests and diagnostics); {@link Integer#MAX_VALUE} when unbounded. */
	int available() {
		return this.permits == null ? Integer.MAX_VALUE : this.permits.availablePermits();
	}
}
