package com.pinpop.extractionjob.infrastructure.persistence;

import com.pinpop.extraction.application.port.in.SocialSourceContract;
import com.pinpop.extraction.application.service.NormalizeInstagramUrlService;
import com.pinpop.extractionjob.application.port.in.ExtractionJobUseCase;
import com.pinpop.extractionjob.application.service.ExtractionJobCursorCodec;
import com.pinpop.extractionjob.application.service.ExtractionJobService;
import com.pinpop.extractionjob.domain.ExtractionResultProfile;
import com.pinpop.extractionjob.infrastructure.crypto.AesGcmExtractionDataCipher;
import com.pinpop.extractionjob.infrastructure.crypto.InMemoryExtractionDigestKeys;
import java.security.SecureRandom;
import java.sql.SQLTransientConnectionException;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdmissionBulkheadTest {

    @Test
    void permitsAreBoundedAndComeBack() {
        var bulkhead = AdmissionBulkhead.of(2, Duration.ofMillis(20));
        assertThat(bulkhead.enter()).isTrue();
        assertThat(bulkhead.enter()).isTrue();
        long started = System.nanoTime();
        assertThat(bulkhead.enter()).isFalse();
        assertThat(System.nanoTime() - started).isGreaterThanOrEqualTo(TimeUnit.MILLISECONDS.toNanos(20));
        bulkhead.exit();
        assertThat(bulkhead.enter()).isTrue();
        bulkhead.exit();
        bulkhead.exit();
        assertThat(bulkhead.available()).isEqualTo(2);
    }

    @Test
    void aWaiterGetsThePermitThatIsReturnedWithinItsWait() throws Exception {
        var bulkhead = AdmissionBulkhead.of(1, Duration.ofSeconds(5));
        assertThat(bulkhead.enter()).isTrue();
        var entered = CompletableFuture.supplyAsync(bulkhead::enter);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!bulkhead.hasWaiters() && System.nanoTime() < deadline) Thread.onSpinWait();
        assertThat(bulkhead.hasWaiters()).isTrue();   // it is parked, not yet through
        assertThat(entered).isNotDone();
        bulkhead.exit();
        assertThat(entered.get(5, TimeUnit.SECONDS)).isTrue();
        bulkhead.exit();
        assertThat(bulkhead.available()).isOne();
    }

    @Test
    void anInterruptedWaiterGetsNoPermitAndKeepsItsInterrupt() throws Exception {
        var bulkhead = AdmissionBulkhead.of(1, Duration.ofSeconds(30));
        assertThat(bulkhead.enter()).isTrue();
        var result = new AtomicBoolean(true);
        var interrupted = new AtomicBoolean();
        var thread = new Thread(() -> { result.set(bulkhead.enter()); interrupted.set(Thread.currentThread().isInterrupted()); });
        thread.start();
        thread.interrupt();
        thread.join(5_000);
        assertThat(thread.isAlive()).isFalse();
        assertThat(result.get()).isFalse();
        assertThat(interrupted.get()).isTrue();
        bulkhead.exit();
        assertThat(bulkhead.available()).isOne();
    }

    @Test
    void unboundedNeverWaitsAndRejectsBadSettings() {
        var unbounded = AdmissionBulkhead.unbounded();
        for (int i = 0; i < 1_000; i++) assertThat(unbounded.enter()).isTrue();
        unbounded.exit();
        assertThat(unbounded.available()).isEqualTo(Integer.MAX_VALUE);
        assertThatThrownBy(() -> AdmissionBulkhead.of(0, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AdmissionBulkhead.of(1, Duration.ofMillis(-1))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noConnectionForTheAdmissionIsAnsweredRetryableAndReturnsThePermit() {
        var asked = new AtomicInteger();
        var noConnection = new AbstractDataSource() {
            @Override public java.sql.Connection getConnection() throws java.sql.SQLException {
                asked.incrementAndGet();
                throw new SQLTransientConnectionException("pinpop-auth - Connection is not available, request timed out after 500ms");
            }
            @Override public java.sql.Connection getConnection(String user, String password) throws java.sql.SQLException {
                return getConnection();
            }
        };
        var keys = new InMemoryExtractionDigestKeys(Map.of("fixture", new byte[32]), "fixture");
        var cipher = new AesGcmExtractionDataCipher(Map.of("fixture", new byte[32]), "fixture", new SecureRandom());
        var bulkhead = AdmissionBulkhead.of(1, Duration.ofMillis(20));
        var store = new JdbcExtractionJobStore(JdbcClient.create(noConnection),
                new TransactionTemplate(new JdbcTransactionManager(noConnection)), cipher, keys).withAdmissionBulkhead(bulkhead);
        var service = new ExtractionJobService(store, new NormalizeInstagramUrlService(),
                new ExtractionJobCursorCodec(keys, ExtractionJobCursorCodec.Query.JOBS_BY_CREATED_AT), Clock.systemUTC(), true, true);
        var answer = service.create(new ExtractionJobUseCase.CreateCommand(UUID.randomUUID(), UUID.randomUUID(),
                "https://www.instagram.com/p/ABCDE/", UUID.randomUUID(), null, ExtractionResultProfile.LEGACY_V1,
                null, false, SocialSourceContract.LEGACY));
        assertThat(answer).isEqualTo(new ExtractionJobUseCase.Rejected(ExtractionJobUseCase.Reason.INTERNAL_RETRYABLE));
        assertThat(asked.get()).isOne();
        assertThat(bulkhead.available()).isOne();
    }
}
