package com.pinpop.extractionjob.infrastructure.persistence;

import com.pinpop.extraction.application.port.in.SocialSourceContract;
import com.pinpop.extraction.application.service.NormalizeInstagramUrlService;
import com.pinpop.extractionjob.application.port.in.ExtractionJobUseCase;
import com.pinpop.extractionjob.application.port.out.ExtractionJobWorkerStore;
import com.pinpop.extractionjob.application.port.out.NaverResultAuthority;
import com.pinpop.extractionjob.application.service.ExtractionJobCursorCodec;
import com.pinpop.extractionjob.application.service.ExtractionJobService;
import com.pinpop.extractionjob.domain.ExtractionResultProfile;
import com.pinpop.extractionjob.infrastructure.crypto.AesGcmExtractionDataCipher;
import com.pinpop.extractionjob.infrastructure.crypto.InMemoryExtractionDigestKeys;
import com.pinpop.savedplacecard.integration.MapVisitPostgresFixture;
import java.security.SecureRandom;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static com.pinpop.extractionjob.application.port.in.ExtractionJobUseCase.Reason.INTERNAL_RETRYABLE;
import static com.pinpop.extractionjob.application.port.in.ExtractionJobUseCase.Reason.RATE_LIMITED;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * #9: admission under overload. Three behaviours, each checked against a real PostgreSQL:
 * a process whose admission permits are all taken answers "retry" without touching the database;
 * at the global in-flight limit a new request is turned away without waiting on the admission lock
 * that every API process shares; and a replay of an accepted request still gets its job at that limit.
 */
class AdmissionOverloadIntegrationTest {

    private static final int LOCK_FIRST = 0x50494e50;
    private static final int LOCK_SECOND = 0x45584a42;
    private static final int GLOBAL_LIMIT = 100;
    private static final int OWNER_LIMIT = 3;

    @Test
    void overloadIsAnsweredWithoutQueueingOnTheSharedAdmissionLock() throws Exception {
        try (var db = new MapVisitPostgresFixture(63, MapVisitPostgresFixture.vectorImage())) {
            int owners = GLOBAL_LIMIT / OWNER_LIMIT + 1;
            List<UUID> ownerIds = new ArrayList<>();
            for (int i = 0; i < owners; i++) ownerIds.add(UUID.randomUUID());
            UUID late = UUID.randomUUID();
            List<UUID> all = new ArrayList<>(ownerIds);
            all.add(late);
            db.reset(all.toArray(UUID[]::new));
            db.admin.sql("update pinpop.place_runtime_state set producer_enabled=true where singleton").update();

            var keys = new InMemoryExtractionDigestKeys(Map.of("fixture", new byte[32]), "fixture");
            var cipher = new AesGcmExtractionDataCipher(Map.of("fixture", new byte[32]), "fixture", new SecureRandom());
            UUID epoch = UUID.randomUUID();
            var authority = new NaverResultAuthority() {
                public UUID currentEpoch(UUID owner, boolean producer) { return epoch; }
                public void requireMetadata(UUID owner, UUID currentEpoch) {}
                public void require(UUID owner, UUID currentEpoch, List<ExtractionJobWorkerStore.Right> rights, boolean producer) {}
            };
            var bulkhead = AdmissionBulkhead.of(1, Duration.ofMillis(50));
            var store = new JdbcExtractionJobStore(db.jdbc, db.tx, cipher, keys)
                    .withNaverAuthority(authority).withAdmissionBulkhead(bulkhead);
            var service = new ExtractionJobService(store, new NormalizeInstagramUrlService(),
                    new ExtractionJobCursorCodec(keys, ExtractionJobCursorCodec.Query.JOBS_BY_CREATED_AT),
                    Clock.systemUTC(), true, true).forNaver(authority, () -> true);

            // 1. Every permit taken: "retry", and nothing written.
            assertThat(bulkhead.enter()).isTrue();
            try {
                assertThat(service.create(command(late, UUID.randomUUID(), 0))).isEqualTo(rejected(INTERNAL_RETRYABLE));
            } finally {
                bulkhead.exit();
            }
            assertThat(db.count("extraction_jobs")).isZero();
            assertThat(bulkhead.available()).isOne();

            // Fill the global in-flight limit (owners take 3 each).
            UUID firstKey = null;
            UUID firstJob = null;
            for (int i = 0; i < GLOBAL_LIMIT; i++) {
                UUID key = UUID.randomUUID();
                var found = (ExtractionJobUseCase.Found) service.create(command(ownerIds.get(i / OWNER_LIMIT), key, i + 1));
                assertThat(found.accepted()).isTrue();
                if (i == 0) { firstKey = key; firstJob = found.job().jobId(); }
            }
            assertThat(db.count("extraction_jobs")).isEqualTo(GLOBAL_LIMIT);
            assertThat(bulkhead.available()).isOne();

            // 2. At the limit, with another process holding the admission lock: answered at once.
            try (var other = DriverManager.getConnection(db.postgres.getJdbcUrl(),
                    db.postgres.getUsername(), db.postgres.getPassword())) {
                try (var lock = other.prepareStatement("select pg_advisory_lock(?, ?)")) {
                    lock.setInt(1, LOCK_FIRST);
                    lock.setInt(2, LOCK_SECOND);
                    lock.execute();
                }
                var atLimit = CompletableFuture.supplyAsync(() -> service.create(command(late, UUID.randomUUID(), 900)));
                assertThat(atLimit.get(5, TimeUnit.SECONDS)).isEqualTo(rejected(RATE_LIMITED));
                // A request the locked path would refuse for itself keeps that answer at the limit.
                var invalid = CompletableFuture.supplyAsync(() -> service.create(new ExtractionJobUseCase.CreateCommand(
                        late, UUID.randomUUID(), "https://vt.tiktok.com/fixture", UUID.randomUUID(), null,
                        ExtractionResultProfile.NAVER_V1, "neutral-v2", false, SocialSourceContract.LEGACY)));
                assertThat(invalid.get(5, TimeUnit.SECONDS)).isEqualTo(rejected(ExtractionJobUseCase.Reason.REQUEST_INVALID));

                // 3. A replay of an accepted request at the limit still finds its job.
                UUID replayKey = firstKey;
                var replay = CompletableFuture.supplyAsync(() -> service.create(command(ownerIds.get(0), replayKey, 1)));
                var replayed = (ExtractionJobUseCase.Found) replay.get(5, TimeUnit.SECONDS);
                assertThat(replayed.job().jobId()).isEqualTo(firstJob);
            }
            assertThat(db.count("extraction_jobs")).isEqualTo(GLOBAL_LIMIT);
            assertThat(db.count("extraction_job_quotas")).isEqualTo(owners);
            assertThat(bulkhead.available()).isOne();
        }
    }

    private static ExtractionJobUseCase.CreateCommand command(UUID owner, UUID key, int n) {
        return new ExtractionJobUseCase.CreateCommand(owner, UUID.randomUUID(),
                "https://www.instagram.com/p/ADM" + String.format("%05d", n) + "/", key, null,
                ExtractionResultProfile.NAVER_V1, "neutral-v2", false, SocialSourceContract.LEGACY);
    }

    private static ExtractionJobUseCase.Rejected rejected(ExtractionJobUseCase.Reason reason) {
        return new ExtractionJobUseCase.Rejected(reason);
    }
}
