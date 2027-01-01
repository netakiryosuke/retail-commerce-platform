package com.netakiryosuke.member.infrastructure.repository;

import com.netakiryosuke.member.domain.entity.IdempotencyRecord;
import com.netakiryosuke.member.domain.valueobject.IdempotencyRecordKey;
import com.netakiryosuke.member.infrastructure.dao.IdempotencyRecordDao;
import com.netakiryosuke.member.test.support.GuardedMemberIdempotencyFixtureDataSource;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "MEMBER_IDEMPOTENCY_TEST_MARKER", matches = "[0-9a-f]{64}")
class JdbcIdempotencyRecordRepositoryIntegrationTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final GuardedMemberIdempotencyFixtureDataSource dataSource = GuardedMemberIdempotencyFixtureDataSource.create(
            System.getenv("MEMBER_IDEMPOTENCY_TEST_URL"), System.getenv("MEMBER_IDEMPOTENCY_TEST_USER"),
            System.getenv("MEMBER_IDEMPOTENCY_TEST_PASSWORD"), System.getenv("MEMBER_IDEMPOTENCY_TEST_MARKER"));
    private final JdbcClient jdbcClient = JdbcClient.create(dataSource);
    private final JdbcIdempotencyRecordRepository repository = new JdbcIdempotencyRecordRepository(
            new IdempotencyRecordDao(jdbcClient), dataSource);
    private final TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));

    @Test
    @DisplayName("成功記録を複合キーで復元し別操作・別主体を混同せず重複上書きを拒否する")
    void roundTripAndDuplicate() {
        // Given
        UUID memberId = UUID.randomUUID();
        IdempotencyRecord original = record(memberId, IdempotencyRecordKey.Operation.REGISTER);
        IdempotencyRecordKey otherOperation = new IdempotencyRecordKey(original.key().actorScopeHash(),
                IdempotencyRecordKey.Operation.UPDATE, original.key().keyHash());
        IdempotencyRecordKey otherSubject = new IdempotencyRecordKey(hash(), original.key().operation(), original.key().keyHash());
        transaction.executeWithoutResult(status -> {
            insertMember(memberId);
            repository.save(original);
        });
        IdempotencyRecord duplicate = IdempotencyRecord.succeeded(original.key(), hash(), "v2", memberId, 1, NOW.plusSeconds(1));

        // When
        Optional<IdempotencyRecord> restored = repository.findById(original.key());

        // Then
        Assertions.assertThat(restored).contains(original);
        Assertions.assertThat(repository.findById(otherOperation)).isEmpty();
        Assertions.assertThat(repository.findById(otherSubject)).isEmpty();
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                transaction.executeWithoutResult(status -> repository.save(duplicate)));
        Assertions.assertThat(repository.findById(original.key())).contains(original);
    }

    @Test
    @DisplayName("現在の会員版と一致しない成功結果を新規に記録しない")
    void rejectsStaleResultVersion() {
        // Given
        UUID memberId = UUID.randomUUID();
        transaction.executeWithoutResult(status -> insertMember(memberId));
        IdempotencyRecord record = IdempotencyRecord.succeeded(
                new IdempotencyRecordKey(hash(), IdempotencyRecordKey.Operation.UPDATE, hash()), hash(),
                "fixture-v1", memberId, 1, NOW);

        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                transaction.executeWithoutResult(status -> repository.save(record)));
        Assertions.assertThat(repository.findById(record.key())).isEmpty();
    }

    @Test
    @DisplayName("会員と成功記録の同一トランザクションを取り消すと両方が残らない")
    void rollsBackTogether() {
        // Given
        UUID memberId = UUID.randomUUID();
        IdempotencyRecord record = record(memberId, IdempotencyRecordKey.Operation.PROMOTE);

        // When
        transaction.executeWithoutResult(status -> {
            insertMember(memberId);
            repository.save(record);
            status.setRollbackOnly();
        });

        // Then
        Assertions.assertThat(repository.findById(record.key())).isEmpty();
        Assertions.assertThat(jdbcClient.sql("SELECT COUNT(*) FROM public.members WHERE id = :id")
                .param("id", memberId).query(Long.class).single()).isZero();
    }

    @Test
    @DisplayName("トランザクション外・読取り専用・別DataSourceの成功記録を拒否する")
    void rejectsWrongTransaction() {
        // Given
        IdempotencyRecord record = record(UUID.randomUUID(), IdempotencyRecordKey.Operation.UPDATE);
        TransactionTemplate readOnly = new TransactionTemplate(transaction.getTransactionManager());
        readOnly.setReadOnly(true);
        GuardedMemberIdempotencyFixtureDataSource another = GuardedMemberIdempotencyFixtureDataSource.create(
                System.getenv("MEMBER_IDEMPOTENCY_TEST_URL"), System.getenv("MEMBER_IDEMPOTENCY_TEST_USER"),
                System.getenv("MEMBER_IDEMPOTENCY_TEST_PASSWORD"), System.getenv("MEMBER_IDEMPOTENCY_TEST_MARKER"));
        TransactionTemplate otherTransaction = new TransactionTemplate(new DataSourceTransactionManager(another));

        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> repository.save(record));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                readOnly.executeWithoutResult(status -> repository.save(record)));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                otherTransaction.executeWithoutResult(status -> repository.save(record)));
    }

    @Test
    @DisplayName("DB自身も成功以外・無効なハッシュ・空鍵版・不存在会員・結果不一致・負版を拒否する")
    void rejectsInvalidDatabaseRows() {
        // Given
        UUID memberId = UUID.randomUUID();
        transaction.executeWithoutResult(status -> insertMember(memberId));

        // When
        // Then
        Assertions.assertThatThrownBy(() -> insertRaw("UNKNOWN", "SUCCEEDED", hash(), "v1", memberId, memberId, 0))
                .isInstanceOf(DataAccessException.class);
        Assertions.assertThatThrownBy(() -> insertRaw("REGISTER", "FAILED", hash(), "v1", memberId, memberId, 0))
                .isInstanceOf(DataAccessException.class);
        Assertions.assertThatThrownBy(() -> insertRaw("REGISTER", "SUCCEEDED", "A".repeat(64), "v1", memberId, memberId, 0))
                .isInstanceOf(DataAccessException.class);
        Assertions.assertThatThrownBy(() -> insertRaw("REGISTER", "SUCCEEDED", hash(), "", memberId, memberId, 0))
                .isInstanceOf(DataAccessException.class);
        UUID missing = UUID.randomUUID();
        Assertions.assertThatThrownBy(() -> insertRaw("REGISTER", "SUCCEEDED", hash(), "v1", missing, missing, 0))
                .isInstanceOf(DataAccessException.class);
        Assertions.assertThatThrownBy(() -> insertRaw("REGISTER", "SUCCEEDED", hash(), "v1", memberId, missing, 0))
                .isInstanceOf(DataAccessException.class);
        Assertions.assertThatThrownBy(() -> insertRaw("REGISTER", "SUCCEEDED", hash(), "v1", memberId, memberId, -1))
                .isInstanceOf(DataAccessException.class);
    }

    private void insertMember(UUID id) {
        jdbcClient.sql("""
                INSERT INTO public.members (id, code, status, version)
                VALUES (:id, :code, 'PROVISIONAL', 0)
                """).param("id", id).param("code", UUID.randomUUID()).update();
    }

    private void insertRaw(String operation, String state, String digest, String keyVersion,
            UUID memberId, UUID resultRef, long version) {
        transaction.executeWithoutResult(status -> jdbcClient.sql("""
                INSERT INTO public.idempotency_records
                    (actor_scope_hash, operation, key_hash, request_digest, hash_key_version,
                     member_id, result_ref, result_version, status, expires_at)
                VALUES (:actorScopeHash, :operation, :keyHash, :requestDigest, :hashKeyVersion,
                        :memberId, :resultRef, :resultVersion, :status, :expiresAt)
                """).param("actorScopeHash", hash()).param("operation", operation).param("keyHash", hash())
                .param("requestDigest", digest).param("hashKeyVersion", keyVersion).param("memberId", memberId)
                .param("resultRef", resultRef).param("resultVersion", version).param("status", state)
                .param("expiresAt", OffsetDateTime.ofInstant(NOW.plusSeconds(604800), ZoneOffset.UTC)).update());
    }

    private static IdempotencyRecord record(UUID memberId, IdempotencyRecordKey.Operation operation) {
        return IdempotencyRecord.succeeded(new IdempotencyRecordKey(hash(), operation, hash()),
                hash(), "fixture-v1", memberId, 0, NOW);
    }

    private static String hash() {
        return UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
    }
}
