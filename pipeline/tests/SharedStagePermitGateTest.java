package com.pinpop.providerconcurrency.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.pinpop.providerconcurrency.application.port.in.AdmissionOutcome;
import com.pinpop.providerconcurrency.application.port.in.ProviderStage;
import com.pinpop.providerconcurrency.application.port.out.SharedStagePermitObservationPort;

class SharedStagePermitGateTest {

	private static final Duration GRACE = Duration.ofSeconds(5);
	private static final Duration LONGEST = Duration.ofSeconds(180);

	private final InMemorySharedStagePermitStore store = new InMemorySharedStagePermitStore();
	private final Recorded recorded = new Recorded();

	@Test
	void leaseLastsUntilTheCallDeadlinePlusTheGrace() {
		AtomicLong now = new AtomicLong(1_000L);
		var gate = new SharedStagePermitGate(this.store, Map.of(ProviderStage.GEMINI, 2), GRACE, LONGEST,
				this.recorded, now::get);

		long requestDeadline = 1_000L + Duration.ofSeconds(40).toNanos();
		var result = gate.acquire(ProviderStage.GEMINI, requestDeadline, requestDeadline, () -> false, true);

		assertThat(result.outcome()).isEqualTo(AdmissionOutcome.GRANTED);
		assertThat(this.store.leases).containsExactly(Duration.ofSeconds(45));
		assertThat(this.recorded.events).contains("attempt GEMINI ACQUIRED", "lease GEMINI truncated=false",
				"wait GEMINI GRANTED attempts=1");
	}

	@Test
	void leaseNeverExceedsTheConfiguredMaximum() {
		var gate = gate(2);

		gate.acquire(ProviderStage.GEMINI, far(), Long.MAX_VALUE, () -> false, true);

		assertThat(this.store.leases).containsExactly(LONGEST);
		assertThat(this.recorded.events).contains("lease GEMINI truncated=true");
	}

	@Test
	void aRequestPastItsDeadlineStillLeasesOnlyTheGrace() {
		AtomicLong now = new AtomicLong(10_000L);
		var gate = new SharedStagePermitGate(this.store, Map.of(ProviderStage.GEMINI, 1), GRACE, LONGEST,
				this.recorded, now::get);

		gate.acquire(ProviderStage.GEMINI, 20_000L, 5_000L, () -> false, true);

		assertThat(this.store.leases).containsExactly(GRACE);
	}

	@Test
	void withoutWaitingABusyStageIsRejectedAfterOneAttempt() {
		var gate = gate(1);
		gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true);

		var second = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, false);

		assertThat(second.outcome()).isEqualTo(AdmissionOutcome.QUEUE_FULL);
		assertThat(second.permit()).isNull();
		assertThat(this.recorded.events).contains("wait GEMINI QUEUE_FULL attempts=1");
	}

	@Test
	void aWaiterTakesTheSlotOnceItIsReturned() throws Exception {
		var gate = gate(1);
		var first = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit();
		var waiting = CompletableFuture.supplyAsync(
				() -> gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true));
		awaitEvent("attempt GEMINI BUSY");

		first.close();

		var second = waiting.get(5, TimeUnit.SECONDS);
		assertThat(second.outcome()).isEqualTo(AdmissionOutcome.GRANTED);
		assertThat(this.store.held(ProviderStage.GEMINI)).isEqualTo(1);
		second.permit().close();
		assertThat(this.store.held(ProviderStage.GEMINI)).isZero();
	}

	@Test
	void callersOfOneProcessAreServedInArrivalOrder() throws Exception {
		var gate = gate(1);
		var holder = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit();
		List<Integer> served = Collections.synchronizedList(new ArrayList<>());
		ExecutorService callers = Executors.newFixedThreadPool(4);
		try {
			List<Future<?>> waiting = new ArrayList<>();
			for (int caller = 1; caller <= 4; caller++) {
				int arrival = caller;
				waiting.add(callers.submit(() -> {
					var permit = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit();
					served.add(arrival);
					permit.close();
				}));
				awaitLine(gate, arrival);
			}

			holder.close();

			for (Future<?> caller : waiting) {
				caller.get(10, TimeUnit.SECONDS);
			}
			assertThat(served).containsExactly(1, 2, 3, 4);
			assertThat(gate.standingInLine(ProviderStage.GEMINI)).isZero();
		}
		finally {
			callers.shutdownNow();
		}
	}

	@Test
	void onlyTheFirstInLineAsksTheStore() throws Exception {
		var gate = gate(1);
		var holder = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit();
		ExecutorService callers = Executors.newFixedThreadPool(3);
		try {
			List<Future<?>> waiting = new ArrayList<>();
			for (int caller = 1; caller <= 3; caller++) {
				waiting.add(callers.submit(
						() -> gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit().close()));
				awaitLine(gate, caller);
			}
			Thread.sleep(400);

			assertThat(this.store.turnedAway()).isEqualTo(1);

			holder.close();
			for (Future<?> caller : waiting) {
				caller.get(10, TimeUnit.SECONDS);
			}
		}
		finally {
			callers.shutdownNow();
		}
	}

	@Test
	void aCallerThatGivesUpLeavesTheLineToTheNextOne() throws Exception {
		var gate = gate(1);
		var holder = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit();
		ExecutorService callers = Executors.newFixedThreadPool(2);
		try {
			long soon = System.nanoTime() + Duration.ofMillis(200).toNanos();
			var impatient = callers.submit(() -> gate.acquire(ProviderStage.GEMINI, soon, far(), () -> false, true));
			awaitLine(gate, 1);
			var patient = callers.submit(() -> gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true));
			awaitLine(gate, 2);

			assertThat(impatient.get(5, TimeUnit.SECONDS).outcome()).isEqualTo(AdmissionOutcome.DEADLINE_EXCEEDED);
			holder.close();

			assertThat(patient.get(5, TimeUnit.SECONDS).outcome()).isEqualTo(AdmissionOutcome.GRANTED);
			assertThat(gate.standingInLine(ProviderStage.GEMINI)).isZero();
		}
		finally {
			callers.shutdownNow();
		}
	}

	@Test
	void aCallerWhoseAttemptNeverComesBackDoesNotHoldUpTheOnesBehindIt() throws Exception {
		var gate = gate(2);
		CountDownLatch deadConnection = new CountDownLatch(1);
		this.store.stallNextAttempt.set(deadConnection);
		ExecutorService callers = Executors.newFixedThreadPool(2);
		try {
			var stuck = callers.submit(() -> gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true));
			assertThat(this.store.stalled.await(5, TimeUnit.SECONDS)).isTrue();
			var behind = callers.submit(() -> gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true));

			assertThat(behind.get(5, TimeUnit.SECONDS).outcome()).isEqualTo(AdmissionOutcome.GRANTED);
			assertThat(stuck.isDone()).isFalse();

			deadConnection.countDown();
			assertThat(stuck.get(5, TimeUnit.SECONDS).outcome()).isEqualTo(AdmissionOutcome.GRANTED);
			assertThat(gate.standingInLine(ProviderStage.GEMINI)).isZero();
		}
		finally {
			deadConnection.countDown();
			callers.shutdownNow();
		}
	}

	@Test
	void aSlotPossiblyTakenIsGivenBackEvenWhenTheWaitEndsWithAnException() {
		// A clock that jumps a second at every reading: the caller's signal is asked again right after the first attempt.
		AtomicLong clock = new AtomicLong(System.nanoTime());
		var gate = new SharedStagePermitGate(this.store, Map.of(ProviderStage.GEMINI, 1), GRACE, LONGEST, this.recorded,
				() -> clock.addAndGet(Duration.ofSeconds(1).toNanos()));
		this.store.acquireFailures = 1;
		this.store.commitBeforeFailing = true;
		AtomicBoolean asked = new AtomicBoolean();

		assertThatThrownBy(() -> gate.acquire(ProviderStage.GEMINI, far(), far(), () -> {
			if (asked.getAndSet(true)) {
				throw new IllegalStateException("cancellation check failed");
			}
			return false;
		}, true)).isInstanceOf(IllegalStateException.class).hasMessage("cancellation check failed");

		assertThat(this.store.held(ProviderStage.GEMINI)).isZero();
		assertThat(this.recorded.events).contains("attempt GEMINI UNDONE");
		assertThat(gate.standingInLine(ProviderStage.GEMINI)).isZero();
	}

	@Test
	void manyReturnsFailingAtOnceAreAllMadeGoodByTheBackgroundReturn() throws Exception {
		var gate = gate(8);
		List<SharedStagePermitGate.Permit> permits = new ArrayList<>();
		for (int slot = 0; slot < 8; slot++) {
			permits.add(gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit());
		}
		this.store.releaseFailures = 12;
		ExecutorService callers = Executors.newFixedThreadPool(8);
		try {
			List<Future<?>> closing = new ArrayList<>();
			for (SharedStagePermitGate.Permit permit : permits) {
				closing.add(callers.submit(permit::close));
			}
			for (Future<?> close : closing) {
				close.get(5, TimeUnit.SECONDS);
			}

			long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
			while (this.store.held(ProviderStage.GEMINI) > 0) {
				assertThat(System.nanoTime()).isLessThan(deadline);
				Thread.sleep(10);
			}
			assertThat(this.recorded.contains("release GEMINI FAILED")).isFalse();
		}
		finally {
			callers.shutdownNow();
		}
	}

	/** The cancellation signal of a caller can be a database read; it is not asked on every poll. */
	@Test
	void aWaitingCallerIsAskedWhetherItWasCancelledOnlyAFewTimesASecond() throws Exception {
		var gate = gate(1);
		var holder = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit();
		AtomicLong asked = new AtomicLong();
		ExecutorService callers = Executors.newFixedThreadPool(2);
		try {
			long began = System.nanoTime();
			var first = callers.submit(() -> gate.acquire(ProviderStage.GEMINI, far(), far(), () -> {
				asked.incrementAndGet();
				return false;
			}, true));
			var behind = callers.submit(() -> gate.acquire(ProviderStage.GEMINI, far(), far(), () -> {
				asked.incrementAndGet();
				return false;
			}, true));
			Thread.sleep(1_500);
			long askedWhileWaiting = asked.get();
			long waited = System.nanoTime() - began;
			holder.close();

			assertThat(first.get(5, TimeUnit.SECONDS).outcome()).isEqualTo(AdmissionOutcome.GRANTED);
			first.get().permit().close();
			assertThat(behind.get(5, TimeUnit.SECONDS).outcome()).isEqualTo(AdmissionOutcome.GRANTED);
			long allowedPerCaller = waited / SharedStagePermitGate.CANCELLATION_CHECK_NANOS + 2;
			assertThat(askedWhileWaiting).isBetween(4L, 2 * allowedPerCaller);
		}
		finally {
			callers.shutdownNow();
		}
	}

	/**
	 * What the database sees from one process is bounded: the shortest pause is 10 ms, halved
	 * at most by the jitter, and only the caller first in line asks.
	 *
	 * <p>Counted over one second, so it pins the average, not every single pause. Its upper
	 * bound catches a shortest pause cut to a few milliseconds and every caller asking; a
	 * shortest pause of 8 ms instead of 10 passes. Its lower bound (40 a second) catches a pause
	 * that stops shrinking with age only once that pause stays above about 33 ms: a fixed
	 * 100 ms fails, a floor of 20 ms passes.
	 */
	@Test
	void oneProcessAsksAtMostTwoHundredTimesASecondHoweverManyCallersWaitAndHoweverLong() throws Exception {
		AtomicLong skew = new AtomicLong();
		var gate = new SharedStagePermitGate(this.store, Map.of(ProviderStage.GEMINI, 1), GRACE, LONGEST,
				this.recorded, () -> System.nanoTime() + skew.get());
		var holder = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit();
		ExecutorService callers = Executors.newFixedThreadPool(3);
		try {
			List<Future<SharedStagePermitGate.Result>> waiting = new ArrayList<>();
			for (int caller = 1; caller <= 3; caller++) {
				long hourAway = System.nanoTime() + Duration.ofHours(1).toNanos();
				waiting.add(callers.submit(() -> gate.acquire(ProviderStage.GEMINI, hourAway, hourAway, () -> false, true)));
				awaitLine(gate, caller);
			}
			// Every caller has now waited ten minutes: no pause rule based on age can be shorter than here.
			skew.addAndGet(Duration.ofMinutes(10).toNanos());
			Thread.sleep(300);
			int before = acquireCalls();
			long began = System.nanoTime();
			Thread.sleep(1_000);
			int asked = acquireCalls() - before;
			double seconds = (System.nanoTime() - began) / 1e9;

			// More than a caller that never asks sooner would (at most 20 a second), never more than 200 a second.
			assertThat(asked / seconds).isBetween(40.0, 205.0);

			holder.close();
			for (Future<SharedStagePermitGate.Result> caller : waiting) {
				caller.get(10, TimeUnit.SECONDS).permit().close();
			}
		}
		finally {
			callers.shutdownNow();
		}
	}

	@Test
	void theLongerACallerHasWaitedTheSoonerItAsksAgain() {
		assertThat(SharedStagePermitGate.pauseAfterWaiting(0L)).isEqualTo(Duration.ofMillis(100).toNanos());
		assertThat(SharedStagePermitGate.pauseAfterWaiting(Duration.ofSeconds(1).toNanos()))
				.isEqualTo(Duration.ofMillis(50).toNanos());
		assertThat(SharedStagePermitGate.pauseAfterWaiting(Duration.ofSeconds(4).toNanos()))
				.isEqualTo(Duration.ofMillis(20).toNanos());
		assertThat(SharedStagePermitGate.pauseAfterWaiting(Duration.ofSeconds(9).toNanos()))
				.isEqualTo(Duration.ofMillis(10).toNanos());
		assertThat(SharedStagePermitGate.pauseAfterWaiting(Duration.ofMinutes(5).toNanos()))
				.isEqualTo(Duration.ofMillis(10).toNanos());
		assertThat(SharedStagePermitGate.pauseAfterWaiting(Long.MAX_VALUE)).isEqualTo(Duration.ofMillis(10).toNanos());
		assertThat(SharedStagePermitGate.pauseAfterWaiting(-1L)).isEqualTo(Duration.ofMillis(100).toNanos());
	}

	@Test
	void waitingStopsAtTheWaitDeadline() {
		var gate = gate(1);
		gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true);

		var late = gate.acquire(ProviderStage.GEMINI, System.nanoTime() + Duration.ofMillis(150).toNanos(), far(),
				() -> false, true);

		assertThat(late.outcome()).isEqualTo(AdmissionOutcome.DEADLINE_EXCEEDED);
		assertThat(this.store.held(ProviderStage.GEMINI)).isEqualTo(1);
	}

	@Test
	void waitingStopsWhenTheRequestIsCancelled() throws Exception {
		var gate = gate(1);
		gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true);
		AtomicBoolean cancelled = new AtomicBoolean();
		var waiting = CompletableFuture.supplyAsync(
				() -> gate.acquire(ProviderStage.GEMINI, far(), far(), cancelled::get, true));
		awaitEvent("attempt GEMINI BUSY");

		cancelled.set(true);

		assertThat(waiting.get(5, TimeUnit.SECONDS).outcome()).isEqualTo(AdmissionOutcome.CANCELLED);
	}

	@Test
	void aStoreFailureIsRetriedUntilASlotIsTaken() {
		var gate = gate(1);
		this.store.acquireFailures = 2;

		var result = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true);

		assertThat(result.outcome()).isEqualTo(AdmissionOutcome.GRANTED);
		assertThat(this.recorded.events).contains("attempt GEMINI ERROR", "wait GEMINI GRANTED attempts=3");
	}

	@Test
	void aSlotTakenByAnAttemptWhoseAnswerWasLostIsGivenBackOnRejection() {
		var gate = gate(1);
		this.store.acquireFailures = 1;
		this.store.commitBeforeFailing = true;

		var result = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, false);

		assertThat(result.outcome()).isEqualTo(AdmissionOutcome.QUEUE_FULL);
		assertThat(this.store.held(ProviderStage.GEMINI)).isZero();
	}

	@Test
	void anAttemptWhoseAnswerWasLostDoesNotLeaveTheCallerOnTwoSlots() {
		var gate = gate(2);
		this.store.acquireFailures = 1;
		this.store.commitBeforeFailing = true;

		var result = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true);

		assertThat(result.outcome()).isEqualTo(AdmissionOutcome.GRANTED);
		assertThat(this.store.held(ProviderStage.GEMINI)).isEqualTo(1);
		result.permit().close();
		assertThat(this.store.held(ProviderStage.GEMINI)).isZero();
	}

	@Test
	void closingTwiceReturnsTheSlotOnce() {
		var gate = gate(1);
		var permit = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit();

		permit.close();
		permit.close();

		assertThat(this.store.releaseCalls).isEqualTo(1);
		assertThat(this.recorded.events).contains("release GEMINI RELEASED");
	}

	@Test
	void aLeaseThatExpiredAndWasRetakenIsReportedAsLost() {
		var gate = gate(1);
		var permit = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit();
		this.store.expireAndRetake(ProviderStage.GEMINI, UUID.randomUUID());

		permit.close();

		assertThat(this.recorded.events).contains("release GEMINI LOST");
		assertThat(this.store.held(ProviderStage.GEMINI)).isEqualTo(1);
	}

	@Test
	void aReturnThatCannotReachTheStoreIsRetriedUntilTheSlotIsBack() throws Exception {
		var gate = gate(1);
		var permit = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit();
		this.store.releaseFailures = 3;

		permit.close();

		awaitEvent("release GEMINI RELEASED_LATE");
		assertThat(this.store.held(ProviderStage.GEMINI)).isZero();
		assertThat(this.recorded.contains("release GEMINI FAILED")).isFalse();
	}

	@Test
	void aStoreOutageShorterThanTheLeaseDoesNotKeepTheSlotFromTheNextCaller() {
		var gate = gate(1);
		var first = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit();
		this.store.releaseFailures = 3;
		first.close();

		long waitDeadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		var second = gate.acquire(ProviderStage.GEMINI, waitDeadline, far(), () -> false, true);

		assertThat(second.outcome()).isEqualTo(AdmissionOutcome.GRANTED);
	}

	@Test
	void aSlotWhoseReturnNeverReachesTheStoreIsReportedOnceItsLeaseHasRunOut() throws Exception {
		AtomicLong now = new AtomicLong(1_000L);
		var gate = new SharedStagePermitGate(this.store, Map.of(ProviderStage.GEMINI, 1), GRACE, LONGEST,
				this.recorded, now::get);
		long callDeadline = 1_000L + Duration.ofSeconds(10).toNanos();
		var permit = gate.acquire(ProviderStage.GEMINI, callDeadline, callDeadline, () -> false, true).permit();
		this.store.releaseFailures = Integer.MAX_VALUE;

		permit.close();
		Thread.sleep(250);
		assertThat(this.recorded.contains("release GEMINI FAILED")).isFalse();
		now.addAndGet(Duration.ofSeconds(15).toNanos());

		awaitEvent("release GEMINI FAILED");
		assertThat(this.store.held(ProviderStage.GEMINI)).isEqualTo(1);
	}

	@Test
	void aReturnWhoseAnswerWasLostIsNotReportedAsALostLease() throws Exception {
		var gate = gate(1);
		var permit = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit();
		this.store.releaseFailures = 1;
		this.store.commitBeforeFailing = true;

		permit.close();

		awaitEvent("release GEMINI RELEASED");
		assertThat(this.store.held(ProviderStage.GEMINI)).isZero();
		assertThat(this.recorded.contains("release GEMINI LOST")).isFalse();
	}

	@Test
	void anObserverThatThrowsDoesNotLoseTheSlot() {
		var gate = new SharedStagePermitGate(this.store, Map.of(ProviderStage.GEMINI, 1), GRACE, LONGEST,
				new SharedStagePermitObservationPort() {
					@Override
					public void waited(ProviderStage stage, String outcome, long nanos, int attempts) {
						throw new IllegalStateException("observer");
					}

					@Override
					public void attempted(ProviderStage stage, String result) {
						throw new IllegalStateException("observer");
					}

					@Override
					public void leased(ProviderStage stage, long nanos, boolean truncated) {
						throw new IllegalStateException("observer");
					}

					@Override
					public void released(ProviderStage stage, String result, long heldNanos) {
						throw new IllegalStateException("observer");
					}
				});

		var result = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true);

		assertThat(result.permit()).isNotNull();
		result.permit().close();
		assertThat(this.store.held(ProviderStage.GEMINI)).isZero();
	}

	@Test
	void anInterruptedHolderStillReturnsItsSlotAndStaysInterrupted() {
		var gate = gate(1);
		var permit = gate.acquire(ProviderStage.GEMINI, far(), far(), () -> false, true).permit();

		Thread.currentThread().interrupt();
		permit.close();

		assertThat(Thread.interrupted()).isTrue();
		assertThat(this.store.held(ProviderStage.GEMINI)).isZero();
	}

	@Test
	void onlyStagesWhoseCallersWaitForOnePermitAndMakeOneCallCanBeCountedAcrossProcesses() {
		for (ProviderStage stage : ProviderStage.values()) {
			if (!java.util.Set.of(ProviderStage.GEMINI, ProviderStage.NAVER_LOCAL, ProviderStage.KAKAO).contains(stage)) {
				assertThatThrownBy(() -> gate(Map.of(stage, 2))).isInstanceOf(IllegalArgumentException.class);
			}
		}
		assertThat(gate(Map.of(ProviderStage.NAVER_LOCAL, 4)).governs(ProviderStage.NAVER_LOCAL)).isTrue();
		assertThat(gate(Map.of(ProviderStage.KAKAO, 4)).governs(ProviderStage.KAKAO)).isTrue();
		assertThatThrownBy(() -> gate(Map.of(ProviderStage.GEMINI, 0))).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> gate(Map.of(ProviderStage.GEMINI, 17))).isInstanceOf(IllegalArgumentException.class);
		var gate = gate(Map.of(ProviderStage.GEMINI, 16));
		assertThat(gate.governs(ProviderStage.GEMINI)).isTrue();
		assertThat(gate.governs(ProviderStage.NAVER_GEOCODE)).isFalse();
		assertThatThrownBy(() -> gate.acquire(ProviderStage.NAVER_GEOCODE, far(), far(), () -> false, true))
				.isInstanceOf(IllegalArgumentException.class);
	}

	private SharedStagePermitGate gate(int geminiSlots) {
		return gate(Map.of(ProviderStage.GEMINI, geminiSlots));
	}

	private SharedStagePermitGate gate(Map<ProviderStage, Integer> capacity) {
		return new SharedStagePermitGate(this.store, capacity, GRACE, LONGEST, this.recorded);
	}

	private int acquireCalls() {
		synchronized (this.store) {
			return this.store.acquireCalls;
		}
	}

	private static long far() {
		return System.nanoTime() + Duration.ofSeconds(30).toNanos();
	}

	private static void awaitLine(SharedStagePermitGate gate, int callers) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		while (gate.standingInLine(ProviderStage.GEMINI) < callers) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("callers never stood in line: " + callers);
			}
			Thread.sleep(2);
		}
	}

	private void awaitEvent(String event) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		while (!this.recorded.contains(event)) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("never observed: " + event);
			}
			Thread.sleep(5);
		}
	}

	private static final class Recorded implements SharedStagePermitObservationPort {

		private final List<String> events = new ArrayList<>();

		synchronized boolean contains(String event) {
			return this.events.contains(event);
		}

		@Override
		public synchronized void waited(ProviderStage stage, String outcome, long nanos, int attempts) {
			this.events.add("wait " + stage + " " + outcome + " attempts=" + attempts);
		}

		@Override
		public synchronized void attempted(ProviderStage stage, String result) {
			this.events.add("attempt " + stage + " " + result);
		}

		@Override
		public synchronized void leased(ProviderStage stage, long nanos, boolean truncated) {
			this.events.add("lease " + stage + " truncated=" + truncated);
		}

		@Override
		public synchronized void released(ProviderStage stage, String result, long heldNanos) {
			this.events.add("release " + stage + " " + result);
		}
	}
}
