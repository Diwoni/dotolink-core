package com.pinpop.providerconcurrency.infrastructure.persistence;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.UUID;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.pinpop.providerconcurrency.application.port.in.ProviderStage;
import com.pinpop.providerconcurrency.application.port.out.SharedStagePermitStore;

/**
 * PostgreSQL slot rows. Both statements run in autocommit: the row lock lives only for the
 * statement, and the slot is held by the row's lease columns, not by a connection.
 *
 * <p>Taking a slot is one UPDATE whose target is picked with FOR UPDATE SKIP LOCKED, so
 * two Workers racing for the same free row never wait on each other: the loser skips the
 * locked row and takes the next one. A row that another Worker committed between this
 * statement's snapshot and its lock is re-checked against the newest version and dropped.
 *
 * <p>Asking again with the same holder returns the slot that holder already has (and
 * extends its lease), so an attempt whose answer was lost cannot leave one caller on two slots.
 */
public final class JdbcSharedStagePermitStore implements SharedStagePermitStore {

	private static final String ACQUIRE = """
			UPDATE pinpop.provider_stage_permits AS taken
			   SET holder = :holder,
			       acquired_at = clock_timestamp(),
			       leased_until = clock_timestamp() + make_interval(secs => :leaseSeconds)
			 WHERE taken.stage = :stage
			   AND taken.slot = (
			       SELECT candidate.slot
			         FROM pinpop.provider_stage_permits AS candidate
			        WHERE candidate.stage = :stage
			          AND candidate.slot <= :capacity
			          AND (candidate.holder IS NULL
			               OR candidate.holder = :holder
			               OR candidate.leased_until <= clock_timestamp())
			        ORDER BY (candidate.holder IS NOT DISTINCT FROM :holder) DESC, candidate.slot
			        LIMIT 1
			          FOR UPDATE SKIP LOCKED)
			RETURNING taken.slot
			""";

	private static final String RELEASE = """
			UPDATE pinpop.provider_stage_permits
			   SET holder = NULL, acquired_at = NULL, leased_until = NULL
			 WHERE stage = :stage AND holder = :holder
			""";

	/**
	 * Each statement touches one row and normally takes well under a millisecond. The limit
	 * keeps a stalled database from holding a waiter past its deadline unnoticed; the driver
	 * cancels the statement and the caller sees a failure it already retries.
	 */
	private static final int STATEMENT_TIMEOUT_SECONDS = 2;

	private static final List<String> LEASE_COLUMNS = List.of("holder", "leased_until", "acquired_at");

	private final JdbcClient jdbc;

	public JdbcSharedStagePermitStore(DataSource dataSource) {
		JdbcTemplate template = new JdbcTemplate(Objects.requireNonNull(dataSource, "dataSource"));
		template.setQueryTimeout(STATEMENT_TIMEOUT_SECONDS);
		this.jdbc = JdbcClient.create(template);
	}

	/**
	 * Refuse to start when the migration that creates the slot rows is missing or too small,
	 * or when this role cannot write the lease columns.
	 */
	public void requireSlots(ProviderStage stage, int capacity) {
		Objects.requireNonNull(stage, "stage");
		for (String column : LEASE_COLUMNS) {
			boolean writable = this.jdbc.sql(
					"SELECT has_column_privilege('pinpop.provider_stage_permits', :column, 'UPDATE')")
					.param("column", column).query(Boolean.class).single();
			if (!writable) {
				throw new IllegalStateException("provider stage permit leases cannot be written by this role");
			}
		}
		int present = this.jdbc.sql("""
				SELECT count(*) FROM pinpop.provider_stage_permits
				 WHERE stage = :stage AND slot <= :capacity
				""").param("stage", stage.name()).param("capacity", capacity).query(Integer.class).single();
		if (present != capacity) {
			throw new IllegalStateException("provider stage permit slots are missing for " + stage);
		}
	}

	@Override
	public OptionalInt tryAcquire(ProviderStage stage, int capacity, UUID holder, Duration lease) {
		Objects.requireNonNull(stage, "stage");
		Objects.requireNonNull(holder, "holder");
		if (capacity < 1 || capacity > 16) {
			throw new IllegalArgumentException("shared stage capacity must be 1..16");
		}
		if (lease == null || lease.isZero() || lease.isNegative()) {
			throw new IllegalArgumentException("lease must be positive");
		}
		return this.jdbc.sql(ACQUIRE)
				.param("holder", holder)
				.param("leaseSeconds", lease.toNanos() / 1_000_000_000.0d)
				.param("stage", stage.name())
				.param("capacity", capacity)
				.query(Integer.class)
				.optional()
				.map(OptionalInt::of)
				.orElseGet(OptionalInt::empty);
	}

	@Override
	public int release(ProviderStage stage, UUID holder) {
		Objects.requireNonNull(stage, "stage");
		Objects.requireNonNull(holder, "holder");
		return this.jdbc.sql(RELEASE)
				.param("stage", stage.name())
				.param("holder", holder)
				.update();
	}
}
