package com.netakiryosuke.inventory.infrastructure.repository;

import com.netakiryosuke.inventory.domain.entity.InventoryAdjustment;
import com.netakiryosuke.inventory.domain.valueobject.AdjustmentId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAdjustmentKind;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.sql.ResultSet;
import java.sql.SQLException;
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

class JdbcInventoryAdjustmentRepositoryTest {
    private final AdjustmentId adjustmentId = new AdjustmentId(UUID.randomUUID());
    private final SkuId skuId = new SkuId(UUID.randomUUID());
    private final Instant occurredAt = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement = Mockito.mock(JdbcClient.StatementSpec.class);
    private final JdbcClient.MappedQuerySpec<InventoryAdjustment> query = Mockito.mock();
    private final JdbcInventoryAdjustmentRepository repository = new JdbcInventoryAdjustmentRepository(jdbcClient);

    @Test
    @DisplayName("調整IDのUUIDで照会し保存行を全属性を持つDomainへ復元する")
    void mapsStoredAdjustment() throws SQLException {
        // Given
        stubStatement();
        stubMapping(row("RECEIPT"));
        InventoryAdjustment expected = new InventoryAdjustment(adjustmentId, skuId, 10, 20,
                InventoryAdjustmentKind.RECEIPT, "reason", "actor", occurredAt);

        // When
        Optional<InventoryAdjustment> result = repository.findById(adjustmentId);

        // Then
        Assertions.assertThat(result).contains(expected);
        Mockito.verify(statement).param("adjustmentId", adjustmentId.value());
        Mockito.verify(query).optional();
    }

    @Test
    @DisplayName("調整IDが存在しない場合は空を返す")
    void returnsEmptyWhenMissing() {
        // Given
        stubStatement();
        Mockito.when(statement.query(Mockito.<RowMapper<InventoryAdjustment>>any())).thenReturn(query);
        Mockito.when(query.optional()).thenReturn(Optional.empty());

        // When
        Optional<InventoryAdjustment> result = repository.findById(adjustmentId);

        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(statement).param("adjustmentId", adjustmentId.value());
        Mockito.verify(query).optional();
    }

    @Test
    @DisplayName("保存行の未知の調整種別を成功として復元しない")
    void rejectsUnknownStoredKind() throws SQLException {
        // Given
        stubStatement();
        stubMapping(row("UNSUPPORTED"));

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.findById(adjustmentId))
                .isInstanceOf(IllegalStateException.class).hasMessage("Invalid stored adjustment kind");
        Mockito.verify(statement).param("adjustmentId", adjustmentId.value());
    }

    private void stubStatement() {
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.param("adjustmentId", adjustmentId.value())).thenReturn(statement);
    }

    private void stubMapping(ResultSet row) {
        Mockito.when(statement.query(Mockito.<RowMapper<InventoryAdjustment>>any())).thenAnswer(invocation -> {
            RowMapper<InventoryAdjustment> mapper = invocation.getArgument(0);
            Mockito.when(query.optional()).thenAnswer(ignored -> Optional.of(mapper.mapRow(row, 0)));
            return query;
        });
    }

    private ResultSet row(String kind) throws SQLException {
        ResultSet row = Mockito.mock(ResultSet.class);
        Mockito.when(row.getObject("id", UUID.class)).thenReturn(adjustmentId.value());
        Mockito.when(row.getObject("sku_id", UUID.class)).thenReturn(skuId.value());
        Mockito.when(row.getObject("delta", Long.class)).thenReturn(10L);
        Mockito.when(row.getObject("resulting_on_hand", Long.class)).thenReturn(20L);
        Mockito.when(row.getString("kind")).thenReturn(kind);
        Mockito.when(row.getString("reason_code")).thenReturn("reason");
        Mockito.when(row.getString("actor_ref")).thenReturn("actor");
        Mockito.when(row.getObject("occurred_at", OffsetDateTime.class))
                .thenReturn(OffsetDateTime.ofInstant(occurredAt, ZoneOffset.UTC));
        return row;
    }
}
