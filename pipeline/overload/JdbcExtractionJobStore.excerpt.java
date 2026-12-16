// 발췌: JdbcExtractionJobStore 중 접수 한도·lock 순서를 정하는 부분만 옮겼다. "…"은 생략한 구간이다.

	@Override
	public Admission admit(AdmissionCommand command) {
		Objects.requireNonNull(command, "command");
		// Busy, not refused: nothing was read or written, so the same request may simply be sent again.
		if (!this.bulkhead.enter()) return new Rejected(Reason.INTERNAL_RETRYABLE);
		try {
            return this.transactions.execute(status -> admitTransaction(command));
        } catch (TikTokAdmissionUnavailable unavailable) {
            return new Rejected(Reason.TIKTOK_ADMISSION_DISABLED);
        } catch (YoutubeAdmissionUnavailable unavailable) {
            return new Rejected(Reason.FEATURE_UNAVAILABLE);
        } catch (CannotCreateTransactionException noConnection) {
            // Thrown while opening the transaction (no pooled connection in time): nothing ran, so
            // the request is retryable, not a server fault.
            return new Rejected(Reason.INTERNAL_RETRYABLE);
        } finally {
            this.bulkhead.exit();
        }
    }

	private Admission admitTransaction(AdmissionCommand command) {
        if(command.caller().resultProfile()==com.pinpop.extractionjob.domain.ExtractionResultProfile.NAVER_V1)NaverJobEpochFence.shared(jdbc);
		// Shed load before the queue: when the global limits are already reached, answer without
		// taking the lock every API process waits on. Counted before the replay lookup below, so an
		// admission of this same key that committed before the count is seen by the lookup and
		// replayed rather than refused. Admission itself is still decided under the lock.
		boolean capacityReached = globalCapacityReached();
		Optional<StoredJob> replayCandidate = storedByRequest(
				command.ownerId(), command.clientRequestId(), false);
		if (replayCandidate.isPresent()) return replay(command, replayCandidate.orElseThrow());
		if (capacityReached) {
			// Answers that depend on the request alone still come first, as they do under the lock.
			Rejected invalid = commandRejection(command, sourcePlatform(command));
			return invalid != null ? invalid : new Rejected(Reason.RATE_LIMITED, false);
		}

		acquireAdmissionLock();
		purgeExpiredRequestKey(command.ownerId(), command.clientRequestId());
		replayCandidate = storedByRequest(command.ownerId(), command.clientRequestId(), true);
		if (replayCandidate.isPresent()) return replay(command, replayCandidate.orElseThrow());
        String sourcePlatform = sourcePlatform(command);
        boolean tiktok = "TIKTOK".equals(sourcePlatform);
        boolean youtube = "YOUTUBE".equals(sourcePlatform);
        Rejected invalid = commandRejection(command, sourcePlatform);
        if (invalid != null) return invalid;

		// … 세션·기기 확인 뒤, 같은 lock 안에서 한도를 다시 세고(quota) Job과 outbox를 저장한다.
	}

	private enum Quota { AVAILABLE, USER, CAPACITY }

    private Quota quota(UUID ownerId, Instant now) {
		long ownerActive = count("""
				select count(*) from pinpop.extraction_jobs
				where owner_id = :owner_id and status in ('QUEUED', 'PROCESSING')
				""", ownerId, now);
		long globalActive = this.jdbc.sql("""
				select count(*) from pinpop.extraction_jobs
				where status in ('QUEUED', 'PROCESSING')
				""").query(Long.class).single();
		Instant utcDayStart = now.truncatedTo(java.time.temporal.ChronoUnit.DAYS);
		Instant utcHourStart = now.truncatedTo(java.time.temporal.ChronoUnit.HOURS);
		long ownerHourly = this.jdbc.sql("""
				select count(*) from pinpop.extraction_jobs
				where owner_id = :owner_id
				  and accepted_at >= :utc_hour_start
				  and accepted_at < :utc_hour_end
				""").param("owner_id", ownerId)
				.param("utc_hour_start", timestamp(utcHourStart))
				.param("utc_hour_end", timestamp(utcHourStart.plus(1, ChronoUnit.HOURS)))
				.query(Long.class).single();
		long globalDaily = this.jdbc.sql("""
				select count(*) from pinpop.extraction_jobs
				where accepted_at >= :utc_day_start
				  and accepted_at < :utc_day_end
				""").param("utc_day_start", timestamp(utcDayStart))
				.param("utc_day_end", timestamp(utcDayStart.plus(1, java.time.temporal.ChronoUnit.DAYS)))
				.query(Long.class).single();
		int ownerDaily = this.jdbc.sql("""
				select coalesce((select accepted_count from pinpop.extraction_job_quotas
				where owner_id = :owner_id and utc_date = (:now::timestamptz at time zone 'UTC')::date
				for update), 0)
				""").param("owner_id", ownerId).param("now", timestamp(now))
				.query(Integer.class).single();
		if (!(ownerActive < OWNER_NONTERMINAL_LIMIT && ownerHourly < OWNER_HOURLY_LIMIT
                && ownerDaily < OWNER_DAILY_LIMIT)) return Quota.USER;
        return globalActive < GLOBAL_NONTERMINAL_LIMIT && this.backlog.allows(globalActive)
                && globalDaily < GLOBAL_DAILY_LIMIT ? Quota.AVAILABLE : Quota.CAPACITY;
	}

	/**
	 * Unlocked look at the two global limits, read before the admission lock.
	 *
	 * <p>It can only err towards rejecting, never admit: a request that passes still meets the full
	 * check under the lock. In-flight jobs may finish between this read and the lock, so a request
	 * turned away here might have fitted a moment later; it gets the retryable 429 of a full system.
	 * Such a request is answered before the checks that need the lock (device or grant binding,
	 * profile and feature checks, its owner's own limits), so it may get this 429 where the locked
	 * path would have given one of those answers, and its 429 is counted as the system's limit
	 * rather than its owner's. Owner limits stay with the locked check and keep their row lock.
	 */
	private boolean globalCapacityReached() {
		if (PERF_LIMITS_DISABLED) return false;
		long[] counts = this.jdbc.sql("""
				with day as (select date_trunc('day', clock_timestamp() at time zone 'UTC') at time zone 'UTC' as start)
				select count(*) filter (where status in ('QUEUED', 'PROCESSING')),
				       count(*) filter (where accepted_at >= day.start and accepted_at < day.start + interval '1 day')
				from pinpop.extraction_jobs, day
				where status in ('QUEUED', 'PROCESSING') or accepted_at >= day.start
				""").query((rows, rowNumber) -> new long[] {rows.getLong(1), rows.getLong(2)}).single();
		long globalActive = counts[0];
		long globalDaily = counts[1];
		return !(globalActive < GLOBAL_NONTERMINAL_LIMIT && this.backlog.allows(globalActive)
				&& globalDaily < GLOBAL_DAILY_LIMIT);
	}

	private void acquireAdmissionLock() {
		this.jdbc.sql("select pg_advisory_xact_lock(:first, :second)")
				.param("first", LOCK_FIRST).param("second", LOCK_SECOND)
				.query((rows, rowNumber) -> Boolean.TRUE).single();
	}
