package com.netakiryosuke.productmaster.infrastructure.persistence;

import com.netakiryosuke.productmaster.application.port.MutationRecordStore.AuditAction;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.IdempotencyRecord;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.MasterAudit;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.MutationScope;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.Operation;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.ResourceType;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcMutationRecordStoreTest {
    private static final Instant EXPIRY = Instant.parse("2027-04-01T00:00:00.123456Z");
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement = Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcMutationRecordStore mutationRecordStore = new JdbcMutationRecordStore(jdbcClient);
    private final MutationScope scope = new MutationScope("a".repeat(64), Operation.CREATE_PRODUCT, "b".repeat(64));
    private final IdempotencyRecord record = new IdempotencyRecord(scope, "c".repeat(64), "v1", UUID.randomUUID(), EXPIRY);

    @Test
    @DisplayName("処理権のINSERTは全複合PKを指定し、一件だけ成功、競合はfalseを返す")
    void insertsRecord() {
        // Given
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1, 0, 2);

        // When
        boolean inserted = mutationRecordStore.tryInsert(record);
        boolean conflict = mutationRecordStore.tryInsert(record);

        // Then
        Assertions.assertThat(inserted).isTrue();
        Assertions.assertThat(conflict).isFalse();
        Assertions.assertThatThrownBy(() -> mutationRecordStore.tryInsert(record)).isInstanceOf(IllegalStateException.class);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        Mockito.verify(jdbcClient, Mockito.times(3)).sql(sql.capture());
        Assertions.assertThat(sql.getValue()).contains("INSERT INTO product_master.idempotency_records",
                "ON CONFLICT (actor_scope_hash, operation, key_hash) DO NOTHING", "'SUCCEEDED'");
        Mockito.verify(statement, Mockito.times(3)).param("actorScopeHash", scope.actorScopeHash());
        Mockito.verify(statement, Mockito.times(3)).param("operation", "createProduct");
        Mockito.verify(statement, Mockito.times(3)).param("keyHash", scope.keyHash());
        Mockito.verify(statement, Mockito.times(3)).param("requestDigest", record.requestDigest());
        Mockito.verify(statement, Mockito.times(3)).param("digestKeyVersion", "v1");
        Mockito.verify(statement, Mockito.times(3)).param("resultId", record.resultId());
        Mockito.verify(statement, Mockito.times(3)).param("expiresAt", OffsetDateTime.ofInstant(EXPIRY, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("別statementで複合PKを行ロックし、格納された鍵版・結果ID・期限をそのまま復元する")
    void mapsLockedRecord() throws Exception {
        // Given
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(resultSet.getString("actor_scope_hash")).thenReturn(scope.actorScopeHash());
        Mockito.when(resultSet.getString("key_hash")).thenReturn(scope.keyHash());
        Mockito.when(resultSet.getString("operation")).thenReturn("createProduct");
        Mockito.when(resultSet.getString("request_digest")).thenReturn(record.requestDigest());
        Mockito.when(resultSet.getString("digest_key_version")).thenReturn("v1");
        Mockito.when(resultSet.getString("status")).thenReturn("SUCCEEDED");
        Mockito.when(resultSet.getObject("result_id", UUID.class)).thenReturn(record.resultId());
        Mockito.when(resultSet.getObject("expires_at", OffsetDateTime.class)).thenReturn(OffsetDateTime.ofInstant(EXPIRY, ZoneOffset.UTC));
        JdbcClient.MappedQuerySpec<IdempotencyRecord> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<IdempotencyRecord>>any())).thenAnswer(invocation -> {
            RowMapper<IdempotencyRecord> mapper = invocation.getArgument(0);
            IdempotencyRecord mappedRecord = mapper.mapRow(resultSet, 0);
            Mockito.when(query.optional()).thenReturn(Optional.of(mappedRecord));
            return query;
        });

        // When
        Optional<IdempotencyRecord> result = mutationRecordStore.lookupForUpdate(scope);

        // Then
        Assertions.assertThat(result).contains(record);
        Assertions.assertThat(result.toString()).doesNotContain(record.requestDigest(), scope.actorScopeHash(), scope.keyHash());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        Mockito.verify(jdbcClient).sql(sql.capture());
        Assertions.assertThat(sql.getValue()).contains("FROM product_master.idempotency_records", "FOR UPDATE",
                "actor_scope_hash = :actorScopeHash", "operation = :operation", "key_hash = :keyHash");
        Mockito.verify(statement).param("actorScopeHash", scope.actorScopeHash());
        Mockito.verify(statement).param("operation", "createProduct");
        Mockito.verify(statement).param("keyHash", scope.keyHash());
    }

    @Test
    @DisplayName("確定は期限列のみを更新し、存在しない行を成功扱いしない")
    void updatesOnlyExpiry() {
        // Given
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1, 0);

        // When
        mutationRecordStore.finalizeExpiry(scope, EXPIRY);

        // Then
        Assertions.assertThatThrownBy(() -> mutationRecordStore.finalizeExpiry(scope, EXPIRY)).isInstanceOf(IllegalStateException.class);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        Mockito.verify(jdbcClient, Mockito.times(2)).sql(sql.capture());
        Assertions.assertThat(sql.getValue()).contains("UPDATE product_master.idempotency_records", "SET expires_at = :expiresAt",
                "actor_scope_hash = :actorScopeHash", "operation = :operation", "key_hash = :keyHash")
                .doesNotContain("request_digest", "digest_key_version", "result_id");
        Mockito.verify(statement, Mockito.times(2)).param("expiresAt", OffsetDateTime.ofInstant(EXPIRY, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("監査をINSERTだけで追記し、内部識別子や理由をtoStringに載せない")
    void appendsAudit() {
        // Given
        MasterAudit audit = new MasterAudit(UUID.fromString("019b6f10-3c00-7000-8000-000000000001"),
                ResourceType.PRODUCT, record.resultId(), 0, "staff-reference", AuditAction.CREATED, "FIXTURE", EXPIRY);
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(1, 0);

        // When
        mutationRecordStore.append(audit);

        // Then
        Assertions.assertThatThrownBy(() -> mutationRecordStore.append(audit)).isInstanceOf(IllegalStateException.class);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        Mockito.verify(jdbcClient, Mockito.times(2)).sql(sql.capture());
        Assertions.assertThat(sql.getValue()).contains("INSERT INTO product_master.master_audits")
                .doesNotContain("SELECT", "UPDATE", "DELETE", "ON CONFLICT");
        Mockito.verify(statement, Mockito.times(2)).param("auditId", audit.id());
        Mockito.verify(statement, Mockito.times(2)).param("resourceType", "PRODUCT");
        Mockito.verify(statement, Mockito.times(2)).param("resourceId", audit.resourceId());
        Mockito.verify(statement, Mockito.times(2)).param("version", 0L);
        Mockito.verify(statement, Mockito.times(2)).param("actorRef", audit.actorRef());
        Mockito.verify(statement, Mockito.times(2)).param("action", "CREATED");
        Mockito.verify(statement, Mockito.times(2)).param("reasonCode", audit.reasonCode());
        Mockito.verify(statement, Mockito.times(2)).param("occurredAt", OffsetDateTime.ofInstant(EXPIRY, ZoneOffset.UTC));
        Assertions.assertThat(audit.toString()).doesNotContain(audit.actorRef(), audit.reasonCode());
    }
}
