package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcPspOperationRepositoryTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement = Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcPspOperationRepository repository = new JdbcPspOperationRepository(jdbcClient);
    private final PspOperation operation = new PspOperation("merchant", PspOperationType.CAPTURE,
            new OperationDigest("a".repeat(64)), new OperationDigest("b".repeat(64)), UUID.randomUUID(), Instant.EPOCH);

    @Test
    @DisplayName("商店・操作・キーの組で取引結果参照と受付時刻を復元する")
    void mapsOperation() throws Exception {
        // Given
        ResultSet row = Mockito.mock(ResultSet.class);
        Mockito.when(row.getBoolean("valid_result")).thenReturn(true);
        Mockito.when(row.getString("merchant_id")).thenReturn(operation.merchantId());
        Mockito.when(row.getString("operation")).thenReturn(operation.operation().name());
        Mockito.when(row.getString("key_hash")).thenReturn(operation.keyHash().value());
        Mockito.when(row.getString("input_hash")).thenReturn(operation.inputHash().value());
        Mockito.when(row.getString("result_ref")).thenReturn(operation.resultId().toString());
        Mockito.when(row.getObject("created_at", OffsetDateTime.class)).thenReturn(operation.createdAt().atOffset(ZoneOffset.UTC));
        JdbcClient.MappedQuerySpec<PspOperation> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<PspOperation>>any())).thenAnswer(invocation -> {
            RowMapper<PspOperation> mapper = invocation.getArgument(0);
            PspOperation mapped = mapper.mapRow(row, 0);
            Mockito.when(query.optional()).thenReturn(Optional.of(mapped));
            return query;
        });
        // When
        Optional<PspOperation> value = repository.findByMerchantIdAndOperationAndKeyHash(operation.merchantId(),
                operation.operation(), operation.keyHash());
        // Then
        Assertions.assertThat(value).contains(operation);
        Mockito.verify(statement).param("merchantId", operation.merchantId());
        Mockito.verify(statement).param("operation", operation.operation().name());
        Mockito.verify(statement).param("keyHash", operation.keyHash().value());
    }

    @Test
    @DisplayName("操作記録は結果参照と商店を束縛し、対応する取引行がなければ拒否する")
    void rejectsMissingResult() {
        // Given
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(0);
        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(operation)).isInstanceOf(IllegalStateException.class);
        Mockito.verify(jdbcClient).sql(Mockito.argThat(sql -> sql.contains("authorization_row.merchant_id = :merchantId")
                && sql.contains("ON CONFLICT DO NOTHING")));
        Mockito.verify(statement).param("merchantId", operation.merchantId());
        Mockito.verify(statement).param("operation", operation.operation().name());
        Mockito.verify(statement).param("resultReference", operation.resultId().toString());
        Mockito.verify(statement).param("createdAt", operation.createdAt().atOffset(ZoneOffset.UTC));
    }

    @Test
    @DisplayName("所属と取引参照の不整合を復元時に安全な固定メッセージで拒否する")
    void rejectsInvalidStoredResult() {
        // Given
        ResultSet row = Mockito.mock(ResultSet.class);
        JdbcClient.MappedQuerySpec<PspOperation> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<PspOperation>>any())).thenAnswer(invocation -> {
            RowMapper<PspOperation> mapper = invocation.getArgument(0);
            PspOperation mapped = mapper.mapRow(row, 0);
            Mockito.when(query.optional()).thenReturn(Optional.of(mapped));
            return query;
        });
        // When・Then
        Assertions.assertThatThrownBy(() -> repository.findByMerchantIdAndOperationAndKeyHash(operation.merchantId(),
                operation.operation(), operation.keyHash())).isInstanceOf(IllegalStateException.class)
                .hasMessage("Stored PSP operation has no authorized result");
    }
}
