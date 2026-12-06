package com.pinpop.extractionjob.application.service;

import com.pinpop.extractionjob.application.port.in.DispatchQueuedExtractionJobsUseCase;
import com.pinpop.extractionjob.application.port.in.RunExtractionJobUseCase.Outcome;
import com.pinpop.extractionjob.application.port.out.ExtractionJobOutboxStore;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * PostgreSQL 작업 큐의 선점과 정리.
 *
 * <ul>
 * <li>선점은 저장소의 {@code FOR UPDATE SKIP LOCKED} 한 트랜잭션으로 끝나고, 파이프라인은 그 밖에서 돈다.</li>
 * <li>남은 처리 시간이 모자란 행은 실행하지 않고 뒤로 미룬다(예전 Relay가 발행 전에 보던 기준과 같다).</li>
 * <li>선점한 행은 Job lease(150초)보다 긴 180초 동안 붙잡는다. Worker가 죽으면 그 뒤 다시 선점된다.</li>
 * <li>재시도 처분은 5초 뒤 다시 선점되게 하고, 그 밖의 처분은 큐 행을 완료 처리한다.</li>
 * </ul>
 */
public final class ExtractionJobQueueDispatchService implements DispatchQueuedExtractionJobsUseCase {

	static final Duration HOLD = Duration.ofSeconds(180);
	static final Duration REQUIRED_REMAINING = Duration.ofSeconds(6);
	static final Duration RETRY_DELAY = Duration.ofSeconds(5);

	private final ExtractionJobOutboxStore queue;
	private final Clock clock;

	public ExtractionJobQueueDispatchService(ExtractionJobOutboxStore queue, Clock clock) {
		this.queue = Objects.requireNonNull(queue, "queue");
		this.clock = Objects.requireNonNull(clock, "clock");
	}

	@Override
	public List<Queued> claim(int limit) {
		if (limit < 1) return List.of();
		List<Queued> ready = new ArrayList<>();
		for (ExtractionJobOutboxStore.Lease lease : this.queue.claim(limit)) {
			if (!this.queue.canPublish(lease, REQUIRED_REMAINING)) {
				retryLater(lease);
				continue;
			}
			// 붙잡지 못한 행은 다른 Poller가 가져갔거나 취소된 것이다. 실행하지 않는다.
			if (this.queue.hold(lease, HOLD)) ready.add(new Held(lease));
		}
		return ready;
	}

	@Override
	public void settle(Queued job, Outcome outcome) {
		ExtractionJobOutboxStore.Lease lease = lease(job);
		if (outcome == Outcome.NACK_REQUEUE) retryLater(lease);
		else this.queue.published(lease);
	}

	@Override
	public void defer(Queued job) {
		retryLater(lease(job));
	}

	private void retryLater(ExtractionJobOutboxStore.Lease lease) {
		this.queue.retry(lease, this.clock.instant().plus(RETRY_DELAY));
	}

	private static ExtractionJobOutboxStore.Lease lease(Queued job) {
		if (!(job instanceof Held held)) throw new IllegalArgumentException("unknown queue handle");
		return held.lease();
	}

	private record Held(ExtractionJobOutboxStore.Lease lease) implements Queued {
		@Override public UUID jobId() { return this.lease.jobId(); }
		@Override public String traceparent() { return this.lease.originTraceparent(); }
		@Override public String toString() { return "Held[" + this.lease.jobId() + "]"; }
	}
}
