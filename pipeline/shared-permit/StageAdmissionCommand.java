package com.pinpop.providerconcurrency.application.port.in;

import java.util.Objects;

public record StageAdmissionCommand(
		AdmissionLease requestLease,
		ProviderStage stage,
		long deadlineNanos,
		CancellationSignal cancellation,
		long waitStartedNanos,
		Long holdDeadlineNanos,
		Long holdForNanos) {

	public static final long START_AT_ACQUIRE = -1L;

	public StageAdmissionCommand(
			AdmissionLease requestLease,
			ProviderStage stage,
			long deadlineNanos,
			CancellationSignal cancellation,
			long waitStartedNanos,
			Long holdDeadlineNanos) {
		this(requestLease, stage, deadlineNanos, cancellation, waitStartedNanos, holdDeadlineNanos, null);
	}

	public StageAdmissionCommand(
			AdmissionLease requestLease,
			ProviderStage stage,
			long deadlineNanos,
			CancellationSignal cancellation,
			long waitStartedNanos) {
		this(requestLease, stage, deadlineNanos, cancellation, waitStartedNanos, null);
	}

	public StageAdmissionCommand(
			AdmissionLease requestLease,
			ProviderStage stage,
			long deadlineNanos,
			CancellationSignal cancellation) {
		this(requestLease, stage, deadlineNanos, cancellation, START_AT_ACQUIRE);
	}

	public StageAdmissionCommand {
		Objects.requireNonNull(requestLease, "requestLease");
		Objects.requireNonNull(stage, "stage");
		Objects.requireNonNull(cancellation, "cancellation");
		if (waitStartedNanos < START_AT_ACQUIRE) {
			throw new IllegalArgumentException("stage wait start must be monotonic");
		}
		if (holdForNanos != null && holdForNanos <= 0) {
			throw new IllegalArgumentException("hold time must be positive");
		}
	}

	/**
	 * States the monotonic instant by which the caller's provider call under this permit has
	 * ended, when that is earlier than the request deadline. A gate that leases the permit
	 * for a fixed time uses it to keep the lease short; without it the request deadline applies.
	 */
	public StageAdmissionCommand heldUntil(long holdDeadlineNanos) {
		return new StageAdmissionCommand(this.requestLease, this.stage, this.deadlineNanos, this.cancellation,
				this.waitStartedNanos, holdDeadlineNanos, this.holdForNanos);
	}

	/**
	 * States how long the caller's provider call runs at most once the permit is granted, for a
	 * caller that sets its call deadline only then. A gate that leases the permit for a fixed time
	 * leases it for no longer than this from the moment it takes it, even when the hold deadline
	 * is further away.
	 */
	public StageAdmissionCommand heldFor(long holdForNanos) {
		return new StageAdmissionCommand(this.requestLease, this.stage, this.deadlineNanos, this.cancellation,
				this.waitStartedNanos, this.holdDeadlineNanos, holdForNanos);
	}
}
