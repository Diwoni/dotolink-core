// 발췌: 공유 자격의 세대(generation) 판정만 옮겼다. 자격 발급·암호화·세션 확인은 생략했다("…").

		Optional<GrantRow> highWater = latestGrant(command.ownerId(), command.installationId(), true);
		long current = highWater.map(GrantRow::generation).orElse(0L);
		boolean relief = false;
		if (command.expectedGrantGeneration() != current || current >= MAX_SAFE) {
			// A client that lost its local grant asks again from 0. Only inactive
			// tombstones of the same installation generation may be cleared early.
			if (!reliefEligible(command, highWater.orElse(null), now)) {
				return rejected(Reason.GRANT_GENERATION_CONFLICT);
			}
			relief = true;
		}

		// … 세션·기기·발급 한도 확인을 모두 통과한 뒤에만 비활성 기록을 지운다.

		if (relief) {
			this.jdbc.sql("""
					delete from pinpop.native_share_ingestion_grants
					where owner_id = :owner and installation_id = :installation
					""").param("owner", command.ownerId())
					.param("installation", command.installationId()).update();
			current = 0L;
		}

		// … generation = current + 1 로 새 자격을 저장한다.

	/** Expected 0 over inactive tombstones only; any live credential or replay keeps the fence. */
	private boolean reliefEligible(IssueGrantCommand command, GrantRow latest, Instant now) {
		if (command.expectedGrantGeneration() != 0L || latest == null || latest.generation() < 1L
				|| !latest.installationGeneration().equals(command.installationGeneration())) {
			return false;
		}
		Boolean live = this.jdbc.sql("""
				select exists (
				  select 1 from pinpop.native_share_ingestion_grants
				  where owner_id = :owner and installation_id = :installation
				    and ((revoked_at is null and expires_at > :now)
				      or (replay_expires_at is not null and replay_expires_at > :now))
				)
				""").param("owner", command.ownerId()).param("installation", command.installationId())
				.param("now", timestamp(now)).query(Boolean.class).single();
		return !Boolean.TRUE.equals(live);
	}
