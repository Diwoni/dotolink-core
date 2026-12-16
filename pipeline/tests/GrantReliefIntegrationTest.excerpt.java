// 발췌: PostgreSQL 통합 테스트 중 세대 판정 시나리오. 준비 코드는 생략했다.

	@Test
	void sweptTombstonesLetTheStuckExpectedZeroRequestReceiveGenerationOne() {
		var access = service(CheckNativeDeliverySessionUseCase.Disposition.ELIGIBLE);
		issue(access, 0);
		issue(access, 1);
		ageAllGrants(true);
		UUID stuckRequest = UUID.randomUUID();

		var relieved = (GrantIssued) access.issueGrant(command(stuckRequest, this.epoch, 0));

		assertThat(relieved.generation()).isEqualTo(1L);
		assertThat(this.relief.consume()).isTrue();
		assertThat(rows()).isEqualTo(1);
		assertThat(access.authenticateGrant(relieved.grant()))
				.isInstanceOf(NativeExtractionAccessUseCase.GrantAuthenticated.class);
		// The old client's exact replay of the same request returns the same credential.
		var replay = (GrantIssued) access.issueGrant(command(stuckRequest, this.epoch, 0));
		assertThat(replay.grant()).isEqualTo(relieved.grant());
		assertThat(this.relief.consume()).isFalse();
		// Normal rotation continues from the relieved generation.
		assertThat(((GrantIssued) access.issueGrant(command(UUID.randomUUID(), this.epoch, 1))).generation())
				.isEqualTo(2L);
	}

	@Test
	void expiredButNotYetSweptGrantIsAlsoInactive() {
		var access = service(CheckNativeDeliverySessionUseCase.Disposition.ELIGIBLE);
		issue(access, 0);
		ageAllGrants(false);

		var relieved = (GrantIssued) access.issueGrant(command(UUID.randomUUID(), this.epoch, 0));

		assertThat(relieved.generation()).isEqualTo(1L);
		assertThat(this.relief.consume()).isTrue();
	}

	@Test
	void liveGrantKeepsTheGenerationFence() {
		var access = service(CheckNativeDeliverySessionUseCase.Disposition.ELIGIBLE);
		var live = issue(access, 0);

		assertRejected(access.issueGrant(command(UUID.randomUUID(), this.epoch, 0)), Reason.GRANT_GENERATION_CONFLICT);
		assertThat(rows()).isEqualTo(1);
		assertThat(access.authenticateGrant(live.grant()))
				.isInstanceOf(NativeExtractionAccessUseCase.GrantAuthenticated.class);
	}

	@Test
	void liveReplayEnvelopeKeepsTheGenerationFence() {
		var access = service(CheckNativeDeliverySessionUseCase.Disposition.ELIGIBLE);
		issue(access, 0);
		jdbc.sql("""
				update pinpop.native_share_ingestion_grants
				set revoked_at = transaction_timestamp(), grant_verifier_key_id = null, grant_verifier = null
				""").update();

		assertRejected(access.issueGrant(command(UUID.randomUUID(), this.epoch, 0)), Reason.GRANT_GENERATION_CONFLICT);
		assertThat(rows()).isEqualTo(1);
	}

	@Test
	void differentInstallationGenerationKeepsTheGenerationFence() {
		var access = service(CheckNativeDeliverySessionUseCase.Disposition.ELIGIBLE);
		issue(access, 0);
		ageAllGrants(true);

		assertRejected(access.issueGrant(command(UUID.randomUUID(), UUID.randomUUID(), 0)),
				Reason.GRANT_GENERATION_CONFLICT);
		assertThat(rows()).isEqualTo(1);
	}

	@Test
	void positiveStaleExpectationIsNeverRelieved() {
		var access = service(CheckNativeDeliverySessionUseCase.Disposition.ELIGIBLE);
		issue(access, 0);
		issue(access, 1);
		ageAllGrants(true);

		assertRejected(access.issueGrant(command(UUID.randomUUID(), this.epoch, 1)), Reason.GRANT_GENERATION_CONFLICT);
		assertThat(rows()).isEqualTo(2);
	}

	@Test
	void ineligibleSessionAndExhaustedQuotaKeepTombstones() {
		var eligible = service(CheckNativeDeliverySessionUseCase.Disposition.ELIGIBLE);
		issue(eligible, 0);
		ageAllGrants(true);

		var ineligible = service(CheckNativeDeliverySessionUseCase.Disposition.PERMANENTLY_INACTIVE);
		assertRejected(ineligible.issueGrant(command(UUID.randomUUID(), this.epoch, 0)), Reason.FEATURE_UNAVAILABLE);
		assertThat(rows()).isEqualTo(1);

		jdbc.sql("update pinpop.extraction_job_quotas set grant_issued_count = 20").update();
		assertRejected(eligible.issueGrant(command(UUID.randomUUID(), this.epoch, 0)), Reason.RATE_LIMITED);
		assertThat(rows()).isEqualTo(1);
	}
