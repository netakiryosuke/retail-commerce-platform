package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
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
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcMockVerificationRepositoryTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement = Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcMockVerificationRepository repository = new JdbcMockVerificationRepository(jdbcClient);
    private final MockVerification verification = new MockVerification(new VerificationId(UUID.randomUUID()),
            new OperationDigest("a".repeat(64)), "key-v1", new PaymentMethodId(UUID.randomUUID()),
            Instant.EPOCH.plusSeconds(300), null);

    @Test
    @DisplayName("未使用の確認を復元し、確認IDと手段IDの両方を取得条件にする")
    void mapsUnusedVerification() throws Exception {
        // Given
        ResultSet row = Mockito.mock(ResultSet.class);
        Mockito.when(row.getObject("id", UUID.class)).thenReturn(verification.id().value());
        Mockito.when(row.getString("token_digest")).thenReturn(verification.tokenDigest().value());
        Mockito.when(row.getString("key_version")).thenReturn(verification.keyVersion());
        Mockito.when(row.getObject("method_id", UUID.class)).thenReturn(verification.paymentMethodId().value());
        Mockito.when(row.getObject("expires_at", OffsetDateTime.class)).thenReturn(verification.expiresAt().atOffset(ZoneOffset.UTC));
        JdbcClient.MappedQuerySpec<MockVerification> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<MockVerification>>any())).thenAnswer(invocation -> {
            RowMapper<MockVerification> mapper = invocation.getArgument(0);
            MockVerification mapped = mapper.mapRow(row, 0);
            Mockito.when(query.optional()).thenReturn(Optional.of(mapped));
            return query;
        });
        // When
        Optional<MockVerification> value = repository.findForUpdateByIdAndPaymentMethodId(verification.id(), verification.paymentMethodId());
        // Then
        Assertions.assertThat(value).contains(verification);
        Mockito.verify(statement).param("verificationId", verification.id().value());
        Mockito.verify(statement).param("paymentMethodId", verification.paymentMethodId().value());
    }

    @Test
    @DisplayName("状態照会は商店と確認IDを単一の所属検索に束縛し未観測なら空を返す")
    void bindsMerchantAndVerificationId() {
        // Given
        JdbcClient.MappedQuerySpec<MockVerification> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<MockVerification>>any())).thenReturn(query);
        Mockito.when(query.optional()).thenReturn(Optional.empty());
        // When
        Optional<MockVerification> value = repository.findByMerchantIdAndId("merchant", verification.id());
        // Then
        Assertions.assertThat(value).isEmpty();
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        Mockito.verify(jdbcClient).sql(sql.capture());
        Assertions.assertThat(sql.getValue()).contains("method_row.id = verification_row.method_id",
                "customer_row.id = method_row.customer_id", "customer_row.merchant_id = :merchantId",
                "verification_row.id = :verificationId").doesNotContain("FOR UPDATE");
        Mockito.verify(statement).param("merchantId", "merchant");
        Mockito.verify(statement).param("verificationId", verification.id().value());
        Mockito.verifyNoMoreInteractions(jdbcClient);
    }

    @Test
    @DisplayName("確認消費の不変証跡と時刻を束縛し、更新行ゼロを拒否する")
    void rejectsConsumptionConflict() {
        // Given
        MockVerification consumed = verification.consume(verification.paymentMethodId(), Instant.EPOCH);
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(0);
        ArgumentCaptor<MapSqlParameterSource> parameters = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(consumed)).isInstanceOf(IllegalStateException.class);
        Mockito.verify(jdbcClient).sql(Mockito.contains("used_at IS NULL"));
        Mockito.verify(statement).paramSource(parameters.capture());
        Assertions.assertThat(parameters.getValue().getValues())
                .containsEntry("acceptedAt", consumed.usedAt().atOffset(ZoneOffset.UTC))
                .containsEntry("tokenDigest", consumed.tokenDigest().value())
                .containsEntry("keyVersion", consumed.keyVersion())
                .containsEntry("expiresAt", consumed.expiresAt().atOffset(ZoneOffset.UTC));
    }
}
