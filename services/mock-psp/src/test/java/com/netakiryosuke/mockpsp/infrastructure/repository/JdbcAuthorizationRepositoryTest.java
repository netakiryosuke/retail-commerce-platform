package com.netakiryosuke.mockpsp.infrastructure.repository;

import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import java.sql.ResultSet;
import java.time.Duration;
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

class JdbcAuthorizationRepositoryTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement = Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcAuthorizationRepository repository = new JdbcAuthorizationRepository(jdbcClient);
    private final Instant acceptedAt = Instant.EPOCH;
    private final Instant effectiveAt = acceptedAt.plusSeconds(10);
    private final Authorization pending = new Authorization(new AuthorizationId(UUID.randomUUID()),
            new PaymentMethodId(UUID.randomUUID()), "merchant", new MerchantAttemptId(UUID.randomUUID()),
            new Money(1000, Money.Currency.JPY), AuthorizationState.PENDING,
            AuthorizationDecision.authorized(effectiveAt, Duration.ofSeconds(60)), null, 0, null, null);

    @Test
    @DisplayName("与信の予定期限と受付証跡を読み取り、確定前の期限は未設定のまま復元する")
    void mapsPendingAuthorization() throws Exception {
        // Given
        ResultSet row = Mockito.mock(ResultSet.class);
        Mockito.when(row.getObject("id", UUID.class)).thenReturn(pending.id().value());
        Mockito.when(row.getObject("method_id", UUID.class)).thenReturn(pending.paymentMethodId().value());
        Mockito.when(row.getString("merchant_id")).thenReturn(pending.merchantId());
        Mockito.when(row.getObject("merchant_attempt_id", UUID.class)).thenReturn(pending.merchantAttemptId().value());
        Mockito.when(row.getLong("amount")).thenReturn(pending.amount().amount());
        Mockito.when(row.getString("currency")).thenReturn("JPY");
        Mockito.when(row.getString("state")).thenReturn("PENDING");
        Mockito.when(row.getString("final_outcome")).thenReturn("AUTHORIZED");
        Mockito.when(row.getObject("effective_at", OffsetDateTime.class)).thenReturn(effectiveAt.atOffset(ZoneOffset.UTC));
        Mockito.when(row.getObject("accepted_at", OffsetDateTime.class)).thenReturn(acceptedAt.atOffset(ZoneOffset.UTC));
        Mockito.when(row.getObject("planned_expires_at", OffsetDateTime.class))
                .thenReturn(pending.decision().plannedExpiresAt().atOffset(ZoneOffset.UTC));
        JdbcClient.MappedQuerySpec<Authorization> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<Authorization>>any())).thenAnswer(invocation -> {
            RowMapper<Authorization> mapper = invocation.getArgument(0);
            Authorization mapped = mapper.mapRow(row, 0);
            Mockito.when(query.optional()).thenReturn(Optional.of(mapped));
            return query;
        });
        // When
        Optional<Authorization> restored = repository.findByMerchantIdAndId(pending.merchantId(), pending.id());
        // Then
        Assertions.assertThat(restored).contains(pending);
        Mockito.verify(statement).param("merchantId", pending.merchantId());
        Mockito.verify(statement).param("authorizationId", pending.id().value());
        Mockito.verify(statement).param("captureId", null);
    }

    @Test
    @DisplayName("売上確定IDの照会は認証済み商店と売上確定IDを単一SQLに束縛する")
    void bindsMerchantAndCaptureIdInSingleQuery() {
        // Given
        CaptureId captureId = new CaptureId(UUID.randomUUID());
        JdbcClient.MappedQuerySpec<Authorization> query = Mockito.mock();
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<Authorization>>any())).thenReturn(query);
        Mockito.when(query.optional()).thenReturn(Optional.empty());
        // When
        Optional<Authorization> restored = repository.findByMerchantIdAndCaptureId("merchant", captureId);
        // Then
        Assertions.assertThat(restored).isEmpty();
        Mockito.verify(jdbcClient).sql(Mockito.contains("authorization_row.merchant_id = :merchantId"));
        Mockito.verify(jdbcClient).sql(Mockito.contains("capture_row.id = CAST(:captureId AS UUID)"));
        Mockito.verify(statement).param("merchantId", "merchant");
        Mockito.verify(statement).param("authorizationId", null);
        Mockito.verify(statement).param("captureId", captureId.value());
        Mockito.verifyNoMoreInteractions(jdbcClient);
    }

    @Test
    @DisplayName("与信の初回保存は所属と予定期限を束縛し、対象行がなければ競合として拒否する")
    void rejectsInsertWithoutOwnedMethod() {
        // Given
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(0);
        ArgumentCaptor<MapSqlParameterSource> parameters = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(pending)).isInstanceOf(IllegalStateException.class);
        Mockito.verify(jdbcClient).sql(Mockito.contains("payment_customer_row.merchant_id = :merchantId"));
        Mockito.verify(statement).paramSource(parameters.capture());
        Assertions.assertThat(parameters.getValue().getValues())
                .containsEntry("merchantId", pending.merchantId())
                .containsEntry("paymentMethodId", pending.paymentMethodId().value())
                .containsEntry("plannedExpiresAt", pending.decision().plannedExpiresAt().atOffset(ZoneOffset.UTC))
                .containsEntry("expiresAt", null);
    }
}
