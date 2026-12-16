package com.pinpop.providerconcurrency.application.service;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import com.pinpop.providerconcurrency.application.port.in.AdmissionLease;
import com.pinpop.providerconcurrency.application.port.in.AdmissionOutcome;
import com.pinpop.providerconcurrency.application.port.in.AdmissionResult;
import com.pinpop.providerconcurrency.application.port.in.DispatcherWorkerLease;
import com.pinpop.providerconcurrency.application.port.in.NaverDiscoveryMode;
import com.pinpop.providerconcurrency.application.port.in.ProviderConcurrencyCoordinator;
import com.pinpop.providerconcurrency.application.port.in.ProviderRoute;
import com.pinpop.providerconcurrency.application.port.in.ProviderStage;
import com.pinpop.providerconcurrency.application.port.in.RequestAdmissionCommand;
import com.pinpop.providerconcurrency.application.port.in.StageAdmissionCommand;
import com.pinpop.providerconcurrency.application.port.in.StageAdmissionResult;
import com.pinpop.providerconcurrency.application.port.in.StageBypassCommand;
import com.pinpop.providerconcurrency.application.port.in.StageLease;
import com.pinpop.providerconcurrency.application.port.in.VerifiedDirectSourceAdmission;

/**
 * Adds the cross-process slot to a stage permit the process-local coordinator has already
 * granted. Local first, shared second: a process never asks for more shared slots than its
 * own stage capacity, and a shared slot is never held by a thread still queued locally.
 *
 * <p>A request that already holds a shared slot does not wait for another permit, shared or
 * not: it is answered at once, as {@link #tryAcquireStage} would answer it. The stage rules
 * let a source discovery request hold two permits, and requests that each hold one slot and
 * wait for another would keep slots from every process until their deadlines. No caller does
 * this today. The check is made when the request asks; a request whose threads ask at the
 * same moment is not covered.
 *
 * <p>One shape is let through: a request that holds only Kakao slots may wait for another Kakao
 * slot. Its Kakao lookups run on two lanes, each on its own dispatcher thread, and a lane takes
 * one permit, makes one exchange and gives the permit back without asking for anything while it
 * holds it. The slot the other lane waits for is therefore always held by a call that is
 * running, not by someone waiting, so no wait can close a loop. The process-local coordinator
 * already lets the second Kakao lane wait while the first holds a permit; answering it at once
 * here would turn a busy slot in another Worker into a failed lookup. The exemption is by stage,
 * not by caller: it rests on Kakao permits in a Worker being taken only by those lanes. A caller
 * that held a Kakao slot and asked for another on the same thread would be let wait too.
 *
 * <p>Everything else is the wrapped coordinator's behaviour, unchanged.
 */
public final class SharedStagePermitCoordinator implements ProviderConcurrencyCoordinator {

	private final ProviderConcurrencyCoordinator local;
	private final SharedStagePermitGate gate;
	/** Shared slots held right now, by request and stage. Guarded by itself. */
	private final Map<AdmissionLease, Map<ProviderStage, Integer>> sharedSlotsHeld = new IdentityHashMap<>();

	public SharedStagePermitCoordinator(ProviderConcurrencyCoordinator local, SharedStagePermitGate gate) {
		this.local = Objects.requireNonNull(local, "local");
		this.gate = Objects.requireNonNull(gate, "gate");
	}

	@Override
	public StageAdmissionResult acquireStage(StageAdmissionCommand command) {
		if (mayNotWait(command.requestLease(), command.stage())) {
			return withSharedSlot(command, this.local.tryAcquireStage(command), false);
		}
		return withSharedSlot(command, this.local.acquireStage(command), true);
	}

	@Override
	public StageAdmissionResult tryAcquireStage(StageAdmissionCommand command) {
		return withSharedSlot(command, this.local.tryAcquireStage(command), false);
	}

	private StageAdmissionResult withSharedSlot(
			StageAdmissionCommand command, StageAdmissionResult admitted, boolean waitAllowed) {
		if (!(admitted instanceof StageAdmissionResult.Granted granted) || !this.gate.governs(command.stage())) {
			return admitted;
		}
		StageLease stage = granted.lease();
		long requestDeadline = command.requestLease().deadlineNanos();
		// The caller's own bound on its provider call when it states one; no call outlives the request.
		long callDeadline = command.holdDeadlineNanos() == null ? requestDeadline
				: Math.min(requestDeadline, command.holdDeadlineNanos());
		SharedStagePermitGate.Result shared;
		try {
			shared = this.gate.acquire(command.stage(), Math.min(command.deadlineNanos(), requestDeadline),
					callDeadline, command.holdForNanos() == null ? Long.MAX_VALUE : command.holdForNanos(),
					command.cancellation(), waitAllowed);
		}
		catch (RuntimeException | Error failure) {
			try {
				abandon(stage, "FAILED", "CONCURRENCY_LIMITED");
			}
			catch (RuntimeException suppressed) {
				failure.addSuppressed(suppressed);
			}
			throw failure;
		}
		if (shared.permit() == null) {
			AdmissionOutcome outcome = shared.outcome();
			abandon(stage, outcome == AdmissionOutcome.DEADLINE_EXCEEDED ? "DEADLINE_EXPIRED"
					: outcome == AdmissionOutcome.CANCELLED ? "CANCELLED" : "REJECTED",
					outcome == AdmissionOutcome.DEADLINE_EXCEEDED ? "REQUEST_DEADLINE_EXCEEDED"
							: outcome == AdmissionOutcome.CANCELLED ? "REQUEST_CANCELLED" : "CONCURRENCY_LIMITED");
			return new StageAdmissionResult.Rejected(outcome);
		}
		holdsOneMore(command.requestLease(), command.stage(), 1);
		return new StageAdmissionResult.Granted(new SharedStageLease(stage, shared.permit(),
				() -> holdsOneMore(command.requestLease(), command.stage(), -1)));
	}

	/** True when the request holds a shared slot and is not a Kakao lane among Kakao lanes. */
	private boolean mayNotWait(AdmissionLease request, ProviderStage asked) {
		synchronized (this.sharedSlotsHeld) {
			Map<ProviderStage, Integer> held = this.sharedSlotsHeld.get(request);
			if (held == null) {
				return false;
			}
			return asked != ProviderStage.KAKAO || !held.keySet().equals(java.util.Set.of(ProviderStage.KAKAO));
		}
	}

	private void holdsOneMore(AdmissionLease request, ProviderStage stage, int change) {
		synchronized (this.sharedSlotsHeld) {
			Map<ProviderStage, Integer> held = this.sharedSlotsHeld.computeIfAbsent(
					request, ignored -> new java.util.EnumMap<>(ProviderStage.class));
			// merge() removes the stage when its count is back to zero; the request goes with its last one.
			held.merge(stage, change, (count, delta) -> count + delta == 0 ? null : count + delta);
			if (held.isEmpty()) {
				this.sharedSlotsHeld.remove(request);
			}
		}
	}

	/** Give the local permit back when no provider call will be made under it. */
	private static void abandon(StageLease stage, String outcome, String reason) {
		try {
			if (stage.isActive()) {
				stage.complete(outcome, reason);
			}
		}
		finally {
			stage.close();
		}
	}

	@Override
	public void recordVerifiedDirectSource(VerifiedDirectSourceAdmission command) {
		this.local.recordVerifiedDirectSource(command);
	}

	@Override
	public boolean openSourceOcrPhase(AdmissionLease lease, SourceOcrTrigger trigger) {
		return this.local.openSourceOcrPhase(lease, trigger);
	}

	@Override
	public void activateNaverDiscovery(AdmissionLease lease, NaverDiscoveryMode mode) {
		this.local.activateNaverDiscovery(lease, mode);
	}

	@Override
	public AdmissionLease requireDayRecommendation(UUID admissionId) {
		return this.local.requireDayRecommendation(admissionId);
	}

	@Override
	public AdmissionResult acquireRequest(RequestAdmissionCommand command) {
		return this.local.acquireRequest(command);
	}

	@Override
	public void recordStageBypass(StageBypassCommand command) {
		this.local.recordStageBypass(command);
	}

	@Override
	public DispatcherWorkerLease registerDispatcherWorker() {
		return this.local.registerDispatcherWorker();
	}

	@Override
	public void recordCleanupTerminal(AdmissionLease requestLease, String outcome, String reason) {
		this.local.recordCleanupTerminal(requestLease, outcome, reason);
	}

	@Override
	public void recordTaskSnapshot(
			ProviderRoute route, long pending, long logicalLanes, long submitted, long live, long runnable) {
		this.local.recordTaskSnapshot(route, pending, logicalLanes, submitted, live, runnable);
	}

	@Override
	public void recordRequestTaskSnapshot(
			AdmissionLease requestLease, long pending, long logicalLanes, long activeExecutions) {
		this.local.recordRequestTaskSnapshot(requestLease, pending, logicalLanes, activeExecutions);
	}

	@Override
	public void recordCancellationResidual(AdmissionLease requestLease) {
		this.local.recordCancellationResidual(requestLease);
	}

	@Override
	public void recordCancellationRemoval(AdmissionLease requestLease, ProviderStage stage, AdmissionOutcome outcome) {
		this.local.recordCancellationRemoval(requestLease, stage, outcome);
	}

	@Override
	public void recordCancellationRemoval(
			AdmissionLease requestLease, ProviderStage stage, AdmissionOutcome outcome, long waitStartedNanos) {
		this.local.recordCancellationRemoval(requestLease, stage, outcome, waitStartedNanos);
	}

	@Override
	public void close() {
		this.local.close();
	}

	private static final class SharedStageLease implements StageLease {

		private final StageLease stage;
		private final SharedStagePermitGate.Permit permit;
		private final Runnable returned;
		private final AtomicBoolean closed = new AtomicBoolean();

		private SharedStageLease(StageLease stage, SharedStagePermitGate.Permit permit, Runnable returned) {
			this.stage = stage;
			this.permit = permit;
			this.returned = returned;
		}

		@Override
		public ProviderStage stage() {
			return this.stage.stage();
		}

		@Override
		public boolean isActive() {
			return this.stage.isActive();
		}

		@Override
		public void bindExecutionOwner() {
			this.stage.bindExecutionOwner();
		}

		@Override
		public void recordDispatch(int callOrdinal) {
			this.stage.recordDispatch(callOrdinal);
		}

		@Override
		public void complete(String outcome, String reason) {
			this.stage.complete(outcome, reason);
		}

		/** Shared slot first, so that the next local holder does not find it still taken. */
		@Override
		public void close() {
			try {
				this.permit.close();
			}
			finally {
				try {
					if (this.closed.compareAndSet(false, true)) {
						this.returned.run();
					}
				}
				finally {
					this.stage.close();
				}
			}
		}
	}
}
