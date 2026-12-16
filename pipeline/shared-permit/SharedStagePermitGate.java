package com.pinpop.providerconcurrency.application.service;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.function.LongUnaryOperator;

import com.pinpop.providerconcurrency.application.port.in.AdmissionOutcome;
import com.pinpop.providerconcurrency.application.port.in.CancellationSignal;
import com.pinpop.providerconcurrency.application.port.in.ProviderStage;
import com.pinpop.providerconcurrency.application.port.out.SharedStagePermitObservationPort;
import com.pinpop.providerconcurrency.application.port.out.SharedStagePermitStore;

/**
 * Second gate behind the process-local coordinator: one slot per provider call, counted
 * across every Worker process through {@link SharedStagePermitStore}.
 *
 * <p>The lease is never renewed. Its length is the time left until the call must have ended,
 * plus a grace: the earlier of the instant the caller's call must end by and, when the caller
 * states how long one call may last ({@code holdForNanos}), now plus that length. A crashed
 * holder therefore blocks its slot for at most that long, and a live holder cannot lose its
 * slot because a renewal failed. The grace also has to cover the time between the grant and
 * the moment the call starts, because a caller that sizes its call from its own clock after
 * the grant can end a little later than the lease assumed.
 *
 * <p>A slot whose return could not reach the store is handed to a background thread, which
 * keeps trying until the slot is back or its lease has run out. Without that, a store
 * outage shorter than a provider call would leave every slot taken for a whole lease.
 *
 * <p>Waiting is polling, because a release in another process cannot wake a thread here.
 * Callers of one process stand in one line in arrival order and only the first in line asks
 * the store; the longer it has waited, the more often it asks. Between processes there is no
 * queue, so the one that has waited longest is only the most likely to get the next slot,
 * not certain to. A release inside this process deliberately wakes nobody: waking local
 * waiters first let one process keep the slots it already had while others starved.
 */
public final class SharedStagePermitGate {

	/**
	 * Stages whose callers take a permit, make one provider call and give the permit back,
	 * waiting for it when none is free. No caller of these waits for a permit while it holds
	 * another one; {@link SharedStagePermitCoordinator} keeps it that way for the shared slot.
	 * Kakao lookups wait for their permit until the lookup's dispatch cutoff; a lookup that gets
	 * none by then is not called and is recorded like one cancelled before dispatch, as a timed
	 * out lookup. A job none of whose places then has a candidate ends as unavailable, the way
	 * it would had the calls timed out. Their two lanes per request are the one case the
	 * coordinator lets wait while holding (see there). The
	 * other Naver discovery stages use the same call
	 * path as NAVER_LOCAL but have not been measured. Apify runs are counted by the run
	 * capacity ledger.
	 *
	 * <p>The count covers the Worker processes that configure it, nothing else: the API process
	 * makes Naver local searches of its own (map and manual search) under its per-process permits.
	 */
	public static final Set<ProviderStage> SHAREABLE = Set.of(ProviderStage.GEMINI, ProviderStage.NAVER_LOCAL, ProviderStage.KAKAO);

	static final long SHORTEST_PAUSE_NANOS = Duration.ofMillis(10).toNanos();
	static final long LONGEST_PAUSE_NANOS = Duration.ofMillis(100).toNanos();
	private static final long SECOND_NANOS = Duration.ofSeconds(1).toNanos();
	/**
	 * How often a waiting caller is asked whether it was cancelled. The signal belongs to the
	 * caller and may read the database, so it is not asked on every poll.
	 */
	static final long CANCELLATION_CHECK_NANOS = Duration.ofMillis(250).toNanos();
	/** A caller whose store attempt has run this long no longer keeps those behind it from asking. */
	static final long STALLED_ATTEMPT_NANOS = Duration.ofSeconds(1).toNanos();
	/** Returns owed beyond this many are left to their leases; the store has been unreachable for a long time. */
	private static final int LONGEST_OWED_QUEUE = 256;
	static final long FIRST_RETURN_PAUSE_NANOS = Duration.ofMillis(100).toNanos();
	static final long LONGEST_RETURN_PAUSE_NANOS = Duration.ofSeconds(1).toNanos();
	private static final System.Logger LOG = System.getLogger(SharedStagePermitGate.class.getName());

	private final SharedStagePermitStore store;
	private final Map<ProviderStage, Integer> capacity;
	private final long graceNanos;
	private final long longestLeaseNanos;
	private final SharedStagePermitObservationPort observations;
	private final LongSupplier nanoTime;
	private final LongUnaryOperator pauseAfterWaiting;
	private final Map<ProviderStage, ArrayDeque<Turn>> lines = new EnumMap<>(ProviderStage.class);
	private final ConcurrentLinkedQueue<Owed> owed = new ConcurrentLinkedQueue<>();
	private final AtomicBoolean returning = new AtomicBoolean();

	public SharedStagePermitGate(
			SharedStagePermitStore store,
			Map<ProviderStage, Integer> capacity,
			Duration grace,
			Duration longestLease,
			SharedStagePermitObservationPort observations) {
		this(store, capacity, grace, longestLease, observations, System::nanoTime);
	}

	SharedStagePermitGate(
			SharedStagePermitStore store,
			Map<ProviderStage, Integer> capacity,
			Duration grace,
			Duration longestLease,
			SharedStagePermitObservationPort observations,
			LongSupplier nanoTime) {
		this(store, capacity, grace, longestLease, observations, nanoTime, SharedStagePermitGate::pauseAfterWaiting);
	}

	/**
	 * @param pauseAfterWaiting nanoseconds the caller first in line pauses before asking again,
	 *                          given the nanoseconds it has waited; other than the default only
	 *                          where pause rules are compared against each other
	 */
	SharedStagePermitGate(
			SharedStagePermitStore store,
			Map<ProviderStage, Integer> capacity,
			Duration grace,
			Duration longestLease,
			SharedStagePermitObservationPort observations,
			LongSupplier nanoTime,
			LongUnaryOperator pauseAfterWaiting) {
		this.store = Objects.requireNonNull(store, "store");
		this.capacity = new EnumMap<>(ProviderStage.class);
		Objects.requireNonNull(capacity, "capacity").forEach((stage, slots) -> {
			if (!SHAREABLE.contains(stage)) {
				throw new IllegalArgumentException("provider stage cannot be counted across processes: " + stage);
			}
			if (slots == null || slots < 1 || slots > 16) {
				throw new IllegalArgumentException("shared stage capacity must be 1..16");
			}
			this.capacity.put(stage, slots);
			this.lines.put(stage, new ArrayDeque<>());
		});
		this.graceNanos = requirePositive(grace, "grace");
		this.longestLeaseNanos = requirePositive(longestLease, "longestLease");
		if (this.longestLeaseNanos <= this.graceNanos) {
			throw new IllegalArgumentException("longest lease must exceed the grace");
		}
		this.observations = Objects.requireNonNull(observations, "observations");
		this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
		this.pauseAfterWaiting = Objects.requireNonNull(pauseAfterWaiting, "pauseAfterWaiting");
	}

	public boolean governs(ProviderStage stage) {
		return this.capacity.containsKey(stage);
	}

	/** Callers of this process waiting for a slot of the stage right now. */
	int standingInLine(ProviderStage stage) {
		ArrayDeque<Turn> line = this.lines.get(stage);
		if (line == null) {
			return 0;
		}
		synchronized (line) {
			return line.size();
		}
	}

	/**
	 * @param waitDeadlineNanos  monotonic instant after which waiting stops
	 * @param leaseDeadlineNanos monotonic instant by which the provider call must have ended
	 */
	public Result acquire(
			ProviderStage stage,
			long waitDeadlineNanos,
			long leaseDeadlineNanos,
			CancellationSignal cancellation,
			boolean waitAllowed) {
		return acquire(stage, waitDeadlineNanos, leaseDeadlineNanos, Long.MAX_VALUE, cancellation, waitAllowed);
	}

	/**
	 * @param waitDeadlineNanos  monotonic instant after which waiting stops
	 * @param leaseDeadlineNanos monotonic instant by which the provider call must have ended
	 * @param holdForNanos       longest the call runs once the slot is taken; the lease is no
	 *                           longer than this from the attempt that takes it, plus the grace
	 */
	public Result acquire(
			ProviderStage stage,
			long waitDeadlineNanos,
			long leaseDeadlineNanos,
			long holdForNanos,
			CancellationSignal cancellation,
			boolean waitAllowed) {
		if (holdForNanos <= 0) {
			throw new IllegalArgumentException("hold time must be positive");
		}
		Integer slots = this.capacity.get(stage);
		if (slots == null) {
			throw new IllegalArgumentException("stage has no shared capacity");
		}
		Objects.requireNonNull(cancellation, "cancellation");
		UUID holder = UUID.randomUUID();
		long started = this.nanoTime.getAsLong();
		// A caller that may not wait asks once without joining the line.
		ArrayDeque<Turn> line = waitAllowed ? this.lines.get(stage) : null;
		Turn turn = new Turn();
		if (line != null) {
			synchronized (line) {
				line.addLast(turn);
			}
		}
		int attempts = 0;
		boolean uncertain = false;
		boolean granted = false;
		long uncertainLeaseEnds = started;
		long cancellationChecked = started - CANCELLATION_CHECK_NANOS;
		AdmissionOutcome rejected;
		try {
			while (true) {
				long now = this.nanoTime.getAsLong();
				if (now - cancellationChecked >= CANCELLATION_CHECK_NANOS) {
					cancellationChecked = now;
					if (cancellation.isCancelled()) {
						rejected = AdmissionOutcome.CANCELLED;
						break;
					}
				}
				if (waitDeadlineNanos - now <= 0) {
					rejected = AdmissionOutcome.DEADLINE_EXCEEDED;
					break;
				}
				if (line != null) {
					Boolean first = firstInLine(line, turn, waitDeadlineNanos - now);
					if (first == null) {
						rejected = AdmissionOutcome.CANCELLED;
						break;
					}
					if (!first) {
						continue;
					}
				}
				long callEnds = Math.min(leaseDeadlineNanos, saturatedAdd(now, holdForNanos));
				long wanted = saturatedAdd(Math.max(0L, callEnds - now), this.graceNanos);
				boolean truncated = wanted > this.longestLeaseNanos;
				long lease = truncated ? this.longestLeaseNanos : wanted;
				// The store adds the lease to its own clock when the statement runs, which is
				// later than `now`: the slot cannot expire before this instant.
				long leaseEnds = now + lease;
				attempts++;
				OptionalInt slot;
				turn.asking(now);
				try {
					slot = this.store.tryAcquire(stage, slots, holder, Duration.ofNanos(lease));
				}
				catch (RuntimeException failure) {
					turn.answered();
					// The statement may have committed before the answer was lost. Keep the same
					// holder so that the final return gives back whatever it took.
					if (!uncertain) {
						warn(stage, "STORE_UNAVAILABLE", failure);
					}
					uncertain = true;
					uncertainLeaseEnds = leaseEnds;
					attempted(stage, "ERROR");
					if (!waitAllowed) {
						rejected = AdmissionOutcome.QUEUE_FULL;
						break;
					}
					// A store that is failing is not asked more often by those who waited longer.
					if (!pause(LONGEST_PAUSE_NANOS, waitDeadlineNanos)) {
						rejected = AdmissionOutcome.CANCELLED;
						break;
					}
					continue;
				}
				turn.answered();
				if (slot.isPresent()) {
					granted = true;
					long acquired = this.nanoTime.getAsLong();
					long leased = lease;
					int tried = attempts;
					// The slot is taken: an observer that throws must not lose the handle to it.
					attempted(stage, "ACQUIRED");
					observe(() -> this.observations.leased(stage, leased, truncated));
					observe(() -> this.observations.waited(stage, "GRANTED", acquired - started, tried));
					return new Result(AdmissionOutcome.GRANTED, new Permit(stage, holder, acquired, leaseEnds));
				}
				attempted(stage, "BUSY");
				if (!waitAllowed) {
					rejected = AdmissionOutcome.QUEUE_FULL;
					break;
				}
				if (!pause(this.pauseAfterWaiting.applyAsLong(now - started), waitDeadlineNanos)) {
					rejected = AdmissionOutcome.CANCELLED;
					break;
				}
			}
		}
		finally {
			if (line != null) {
				synchronized (line) {
					line.remove(turn);
					line.notifyAll();
				}
			}
			// Also when something other than a store failure ends the wait: an attempt whose
			// answer was lost may have taken a slot that nobody will use.
			if (uncertain && !granted) {
				int undone = tryReturn(stage, holder);
				if (undone > 0) {
					attempted(stage, "UNDONE");
				}
				else if (undone < 0) {
					returnLater(new Owed(stage, holder, started, uncertainLeaseEnds, false));
				}
			}
		}
		long waited = this.nanoTime.getAsLong() - started;
		int tried = attempts;
		String outcome = rejected.name();
		observe(() -> this.observations.waited(stage, outcome, waited, tried));
		return new Result(rejected, null);
	}

	/**
	 * Pause between two attempts of the caller first in line: 100 ms divided by one plus the
	 * seconds it has waited, never under 10 ms. Whoever has waited longer asks more often and
	 * so is more likely to be the one that finds a slot just returned by another process.
	 */
	static long pauseAfterWaiting(long waitedNanos) {
		long byAge = LONGEST_PAUSE_NANOS * SECOND_NANOS / (SECOND_NANOS + Math.max(0L, waitedNanos));
		return Math.max(SHORTEST_PAUSE_NANOS, Math.min(LONGEST_PAUSE_NANOS, byAge));
	}

	/**
	 * Waits a little for this caller's turn when it is not first in line.
	 *
	 * @return whether it is first now, or null when the thread was interrupted
	 */
	private Boolean firstInLine(ArrayDeque<Turn> line, Turn turn, long remainingNanos) {
		synchronized (line) {
			if (mayAsk(line, turn)) {
				return true;
			}
			// Short enough to notice a cancelled request or an expired deadline while standing in line.
			long nanos = Math.max(1L, Math.min(LONGEST_PAUSE_NANOS, remainingNanos));
			try {
				line.wait(nanos / 1_000_000L, (int) (nanos % 1_000_000L));
			}
			catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				return null;
			}
			return mayAsk(line, turn);
		}
	}

	/**
	 * First in line, or behind only callers whose attempt has not come back for a while: one
	 * thread stuck on a dead connection must not hold up everyone behind it.
	 */
	private boolean mayAsk(ArrayDeque<Turn> line, Turn turn) {
		long now = this.nanoTime.getAsLong();
		for (Turn ahead : line) {
			if (ahead == turn) {
				return true;
			}
			if (!ahead.stalled(now)) {
				return false;
			}
		}
		return false;
	}

	/** @return false when the thread was interrupted */
	private boolean pause(long pauseNanos, long waitDeadlineNanos) {
		long jittered = pauseNanos / 2 + ThreadLocalRandom.current().nextLong(pauseNanos / 2 + 1);
		long nanos = Math.min(jittered, Math.max(1L, waitDeadlineNanos - this.nanoTime.getAsLong()));
		try {
			Thread.sleep(nanos / 1_000_000L, (int) (nanos % 1_000_000L));
			return true;
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	/** One attempt. @return slots given back, or -1 when the store could not be reached */
	private int tryReturn(ProviderStage stage, UUID holder) {
		// An interrupted thread cannot borrow a connection; the slot must still go back.
		boolean interrupted = Thread.interrupted();
		try {
			return this.store.release(stage, holder);
		}
		catch (RuntimeException failure) {
			warn(stage, "RETURN_DEFERRED", failure);
			return -1;
		}
		finally {
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
		}
	}

	private void returnLater(Owed slot) {
		if (this.owed.size() >= LONGEST_OWED_QUEUE) {
			if (slot.granted()) {
				released(slot.stage(), "FAILED", this.nanoTime.getAsLong() - slot.since());
			}
			return;
		}
		this.owed.add(slot);
		if (this.returning.compareAndSet(false, true)) {
			try {
				Thread thread = new Thread(this::returnOwed, "provider-shared-permit-return");
				thread.setDaemon(true);
				thread.start();
			}
			catch (RuntimeException | Error failure) {
				// No thread could be started. The next failed return tries again; until then
				// the slot is left to its lease.
				this.returning.set(false);
			}
		}
	}

	/** Runs only while a return is owed; ends when every owed slot is back or expired. */
	private void returnOwed() {
		boolean handedOver = false;
		try {
			handedOver = drainOwed();
		}
		finally {
			if (!handedOver) {
				// Ended by something unexpected: let the next failed return start a new thread.
				this.returning.set(false);
			}
		}
	}

	/** @return true once this thread has given up the returning role itself */
	private boolean drainOwed() {
		long pause = FIRST_RETURN_PAUSE_NANOS;
		while (true) {
			Owed slot = this.owed.peek();
			if (slot == null) {
				this.returning.set(false);
				if (this.owed.isEmpty() || !this.returning.compareAndSet(false, true)) {
					return true;
				}
				continue;
			}
			long now = this.nanoTime.getAsLong();
			if (slot.leaseEnds() - now <= 0) {
				// The store frees the slot by itself from here on.
				this.owed.poll();
				if (slot.granted()) {
					released(slot.stage(), "FAILED", now - slot.since());
				}
				continue;
			}
			int returned;
			try {
				returned = this.store.release(slot.stage(), slot.holder());
			}
			catch (RuntimeException failure) {
				try {
					Thread.sleep(pause / 1_000_000L);
				}
				catch (InterruptedException interrupted) {
					return false;
				}
				pause = Math.min(pause * 2, LONGEST_RETURN_PAUSE_NANOS);
				continue;
			}
			pause = FIRST_RETURN_PAUSE_NANOS;
			this.owed.poll();
			if (slot.granted()) {
				// RELEASED when nothing was left to return although the lease had not run out:
				// the first attempt had given the slot back and only its answer was lost.
				released(slot.stage(), returned > 0 ? "RELEASED_LATE" : "RELEASED",
						this.nanoTime.getAsLong() - slot.since());
			}
			else if (returned > 0) {
				attempted(slot.stage(), "UNDONE");
			}
		}
	}

	private void attempted(ProviderStage stage, String outcome) {
		observe(() -> this.observations.attempted(stage, outcome));
	}

	private void released(ProviderStage stage, String outcome, long heldNanos) {
		observe(() -> this.observations.released(stage, outcome, heldNanos));
	}

	/** Observation must not change whether a slot is taken or returned. */
	private static void observe(Runnable observation) {
		try {
			observation.run();
		}
		catch (RuntimeException ignored) {
			// Counters are diagnostics only.
		}
	}

	private static void warn(ProviderStage stage, String event, RuntimeException failure) {
		try {
			// The exception type only: a driver message can carry connection details.
			LOG.log(System.Logger.Level.WARNING, "provider={0} stage=SHARED_PERMIT event={1} cause={2}",
					stage, event, failure.getClass().getSimpleName());
		}
		catch (RuntimeException ignored) {
			// Diagnostics cannot change permit handling.
		}
	}

	private static long requirePositive(Duration duration, String name) {
		if (duration == null || duration.isZero() || duration.isNegative()) {
			throw new IllegalArgumentException(name + " must be positive");
		}
		return duration.toNanos();
	}

	private static long saturatedAdd(long left, long right) {
		long sum = left + right;
		return sum < 0 ? Long.MAX_VALUE : sum;
	}

	public record Result(AdmissionOutcome outcome, Permit permit) {
	}

	/** One caller's place in the line of its process. */
	private static final class Turn {

		private volatile boolean asking;
		private volatile long askingSince;

		void asking(long now) {
			this.askingSince = now;
			this.asking = true;
		}

		void answered() {
			this.asking = false;
		}

		boolean stalled(long now) {
			return this.asking && now - this.askingSince > STALLED_ATTEMPT_NANOS;
		}
	}

	/** One held slot. Closing twice is harmless. */
	public final class Permit implements AutoCloseable {

		private final ProviderStage stage;
		private final UUID holder;
		private final long acquired;
		private final long leaseEnds;
		private final AtomicBoolean closed = new AtomicBoolean();

		private Permit(ProviderStage stage, UUID holder, long acquired, long leaseEnds) {
			this.stage = stage;
			this.holder = holder;
			this.acquired = acquired;
			this.leaseEnds = leaseEnds;
		}

		@Override
		public void close() {
			if (!this.closed.compareAndSet(false, true)) {
				return;
			}
			int returned = tryReturn(this.stage, this.holder);
			if (returned < 0) {
				returnLater(new Owed(this.stage, this.holder, this.acquired, this.leaseEnds, true));
				return;
			}
			released(this.stage, returned == 0 ? "LOST" : "RELEASED",
					SharedStagePermitGate.this.nanoTime.getAsLong() - this.acquired);
		}
	}

	/**
	 * A slot this process may still hold in the store although its return failed.
	 *
	 * @param since     monotonic instant the hold is measured from
	 * @param leaseEnds monotonic instant after which the store has freed the slot by itself
	 * @param granted   false when the slot was only possibly taken by an attempt whose answer was lost
	 */
	private record Owed(ProviderStage stage, UUID holder, long since, long leaseEnds, boolean granted) {
	}
}
