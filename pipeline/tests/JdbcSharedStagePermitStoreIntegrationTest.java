package com.pinpop.providerconcurrency.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.pinpop.providerconcurrency.application.port.in.ProviderStage;

/**
 * Real PostgreSQL with the repository's own migrations and runtime provisioning; every store
 * call goes through the runtime role, as a Worker's would.
 */
class JdbcSharedStagePermitStoreIntegrationTest {

	private static SharedStagePermitTestDatabase database;
	private static JdbcClient admin;
	private static DriverManagerDataSource runtime;

	private JdbcSharedStagePermitStore store;

	@BeforeAll
	static void startDatabase() throws Exception {
		database = SharedStagePermitTestDatabase.start();
		admin = database.admin();
		runtime = database.runtimeDataSource();
	}

	@AfterAll
	static void stopDatabase() {
		if (database != null) {
			database.close();
		}
	}

	@BeforeEach
	void freeEverySlot() {
		database.freeEverySlot();
		this.store = new JdbcSharedStagePermitStore(runtime);
	}

	@Test
	void theMigrationsSeedSixteenFreeSlotsForGeminiNaverLocalAndKakaoAndNothingElse() {
		assertThat(admin.sql("""
				select stage || ':' || count(*) || ':' || count(holder)
				  from pinpop.provider_stage_permits group by stage order by stage
				""").query(String.class).list()).containsExactly("GEMINI:16:0", "KAKAO:16:0", "NAVER_LOCAL:16:0");
		assertThatThrownBy(() -> admin.sql(
				"insert into pinpop.provider_stage_permits(stage, slot) values ('TAVILY', 1)").update())
				.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> admin.sql(
				"insert into pinpop.provider_stage_permits(stage, slot) values ('GEMINI', 17)").update())
				.isInstanceOf(DataAccessException.class);
	}

	/**
	 * Waiting is polling, so the statement runs thousands of times without finding a slot. Such
	 * a run must stay a read: no transaction id, hence no commit record and no row version.
	 */
	@Test
	void anAttemptThatFindsNoFreeSlotIsNotAssignedATransactionIdAndOneThatTakesASlotIs() throws Exception {
		UUID holder = UUID.randomUUID();
		assertThat(this.store.tryAcquire(ProviderStage.GEMINI, 1, holder, Duration.ofSeconds(30))).hasValue(1);
		var oneConnection = new SingleConnectionDataSource(database.jdbcUrl(),
				SharedStagePermitTestDatabase.RUNTIME_USER, SharedStagePermitTestDatabase.RUNTIME_PASSWORD, true);
		try {
			oneConnection.setAutoCommit(false);
			var sameTransaction = JdbcClient.create(oneConnection);
			var waiting = new JdbcSharedStagePermitStore(oneConnection);
			String assigned = "select pg_current_xact_id_if_assigned() is not null";

			assertThat(waiting.tryAcquire(ProviderStage.GEMINI, 1, UUID.randomUUID(), Duration.ofSeconds(30))).isEmpty();
			assertThat(sameTransaction.sql(assigned).query(Boolean.class).single()).isFalse();
			oneConnection.getConnection().rollback();

			assertThat(this.store.release(ProviderStage.GEMINI, holder)).isEqualTo(1);
			assertThat(waiting.tryAcquire(ProviderStage.GEMINI, 1, UUID.randomUUID(), Duration.ofSeconds(30))).hasValue(1);
			assertThat(sameTransaction.sql(assigned).query(Boolean.class).single()).isTrue();
			oneConnection.getConnection().rollback();
		}
		finally {
			oneConnection.destroy();
		}
	}

	@Test
	void startupCheckAcceptsTheProvisionedRoleAndRefusesMissingSlotsOrAReadOnlyRole() {
		this.store.requireSlots(ProviderStage.GEMINI, 16);
		assertThatThrownBy(() -> this.store.requireSlots(ProviderStage.GEMINI, 17))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("missing");

		admin.sql("revoke update (acquired_at) on pinpop.provider_stage_permits from pinpop_auth_runtime").update();
		try {
			assertThatThrownBy(() -> this.store.requireSlots(ProviderStage.GEMINI, 4))
					.isInstanceOf(IllegalStateException.class).hasMessageContaining("cannot be written");
		}
		finally {
			admin.sql("grant update (acquired_at) on pinpop.provider_stage_permits to pinpop_auth_runtime").update();
		}
	}

	@Test
	void slotsAreTakenInOrderUpToTheCapacityAndNoFurther() {
		UUID first = UUID.randomUUID();
		UUID second = UUID.randomUUID();

		assertThat(take(first, 2)).hasValue(1);
		assertThat(take(second, 2)).hasValue(2);
		assertThat(take(UUID.randomUUID(), 2)).isEmpty();
		assertThat(take(UUID.randomUUID(), 3)).hasValue(3);

		assertThat(this.store.release(ProviderStage.GEMINI, first)).isEqualTo(1);
		assertThat(take(UUID.randomUUID(), 2)).hasValue(1);
	}

	@Test
	void naverLocalSlotsAreCountedApartFromGeminiSlots() {
		this.store.requireSlots(ProviderStage.NAVER_LOCAL, 4);
		UUID gemini = UUID.randomUUID();
		UUID naver = UUID.randomUUID();

		assertThat(take(gemini, 1)).hasValue(1);
		assertThat(this.store.tryAcquire(ProviderStage.NAVER_LOCAL, 1, naver, Duration.ofSeconds(15))).hasValue(1);
		assertThat(this.store.tryAcquire(ProviderStage.NAVER_LOCAL, 1, UUID.randomUUID(), Duration.ofSeconds(15)))
				.isEmpty();

		assertThat(this.store.release(ProviderStage.NAVER_LOCAL, naver)).isEqualTo(1);
		assertThat(this.store.release(ProviderStage.NAVER_LOCAL, gemini)).isZero();
		assertThat(this.store.release(ProviderStage.GEMINI, gemini)).isEqualTo(1);
	}

	@Test
	void askingAgainWithTheSameHolderReturnsItsSlotInsteadOfASecondOne() {
		UUID holder = UUID.randomUUID();
		take(UUID.randomUUID(), 3);

		assertThat(take(holder, 3)).hasValue(2);
		assertThat(take(holder, 3)).hasValue(2);

		assertThat(held()).isEqualTo(2);
		assertThat(this.store.release(ProviderStage.GEMINI, holder)).isEqualTo(1);
	}

	@Test
	void anExpiredLeaseIsTakenByTheNextCallerAndTheOldHolderLearnsItLostTheSlot() throws Exception {
		UUID crashed = UUID.randomUUID();
		UUID next = UUID.randomUUID();
		assertThat(this.store.tryAcquire(ProviderStage.GEMINI, 1, crashed, Duration.ofMillis(300))).hasValue(1);
		assertThat(take(next, 1)).as("lease still live").isEmpty();

		Thread.sleep(400);

		assertThat(take(next, 1)).hasValue(1);
		assertThat(this.store.release(ProviderStage.GEMINI, crashed)).as("old holder").isZero();
		assertThat(admin.sql("select holder from pinpop.provider_stage_permits where stage = 'GEMINI' and slot = 1")
				.query(UUID.class).single()).isEqualTo(next);
	}

	@Test
	void expiryIsJudgedByTheDatabaseClockNotTheCallersClock() {
		UUID holder = UUID.randomUUID();
		take(holder, 1);

		// Only the database row decides: moving its expiry into the past frees the slot at once.
		admin.sql("update pinpop.provider_stage_permits set leased_until = clock_timestamp() - interval '1 second' "
				+ "where holder = :holder").param("holder", holder).update();

		assertThat(take(UUID.randomUUID(), 1)).hasValue(1);
	}

	@Test
	void concurrentWorkersNeverHoldMoreSlotsThanTheCapacity() throws Exception {
		int capacity = 4;
		int workers = 12;
		int rounds = 150;
		AtomicInteger holding = new AtomicInteger();
		AtomicInteger peak = new AtomicInteger();
		AtomicInteger granted = new AtomicInteger();
		CyclicBarrier start = new CyclicBarrier(workers);
		ExecutorService pool = Executors.newFixedThreadPool(workers);
		try {
			List<Future<?>> running = new ArrayList<>();
			for (int worker = 0; worker < workers; worker++) {
				running.add(pool.submit(() -> {
					var own = new JdbcSharedStagePermitStore(runtime);
					start.await();
					for (int round = 0; round < rounds; round++) {
						UUID holder = UUID.randomUUID();
						if (own.tryAcquire(ProviderStage.GEMINI, capacity, holder, Duration.ofSeconds(30)).isPresent()) {
							peak.accumulateAndGet(holding.incrementAndGet(), Math::max);
							granted.incrementAndGet();
							assertThat(held()).isLessThanOrEqualTo(capacity);
							holding.decrementAndGet();
							assertThat(own.release(ProviderStage.GEMINI, holder)).isEqualTo(1);
						}
					}
					return null;
				}));
			}
			for (Future<?> one : running) {
				one.get(120, TimeUnit.SECONDS);
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(peak.get()).isLessThanOrEqualTo(capacity);
		assertThat(granted.get()).isGreaterThan(capacity);
		assertThat(held()).isZero();
	}

	@Test
	void aBusyStageAnswersAtOnceInsteadOfWaitingForTheRowLock() throws Exception {
		// Another session holds the only free row's lock inside an open transaction.
		try (var blocker = runtime.getConnection()) {
			blocker.setAutoCommit(false);
			try (var statement = blocker.createStatement()) {
				statement.execute("select 1 from pinpop.provider_stage_permits "
						+ "where stage = 'GEMINI' and slot = 1 for update");
			}
			long started = System.nanoTime();

			OptionalInt slot = take(UUID.randomUUID(), 1);

			assertThat(slot).isEmpty();
			assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
			blocker.rollback();
		}
	}

	@Test
	void theRuntimeRoleCanOnlyMoveLeasesNeverAddRemoveOrRenameSlots() {
		JdbcClient worker = JdbcClient.create(runtime);

		assertThatThrownBy(() -> worker.sql(
				"insert into pinpop.provider_stage_permits(stage, slot) values ('GEMINI', 17)").update())
				.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> worker.sql("delete from pinpop.provider_stage_permits").update())
				.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> worker.sql(
				"update pinpop.provider_stage_permits set slot = 16 where stage = 'GEMINI' and slot = 1").update())
				.isInstanceOf(DataAccessException.class);
	}

	@Test
	void argumentsOutsideTheSchemaBoundsAreRefusedBeforeAnyStatementRuns() {
		UUID holder = UUID.randomUUID();
		assertThatThrownBy(() -> this.store.tryAcquire(ProviderStage.GEMINI, 0, holder, Duration.ofSeconds(1)))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> this.store.tryAcquire(ProviderStage.GEMINI, 17, holder, Duration.ofSeconds(1)))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> this.store.tryAcquire(ProviderStage.GEMINI, 1, holder, Duration.ZERO))
				.isInstanceOf(IllegalArgumentException.class);
	}

	private OptionalInt take(UUID holder, int capacity) {
		return this.store.tryAcquire(ProviderStage.GEMINI, capacity, holder, Duration.ofSeconds(30));
	}

	private static int held() {
		return admin.sql("select count(*) from pinpop.provider_stage_permits where stage = 'GEMINI' "
				+ "and holder is not null and leased_until > clock_timestamp()").query(Integer.class).single();
	}
}
