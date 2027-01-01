package com.netakiryosuke.inventory.infrastructure.repository;

import com.netakiryosuke.inventory.domain.entity.InventoryAdjustment;
import com.netakiryosuke.inventory.domain.valueobject.AdjustmentId;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAdjustmentKind;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class JdbcInventoryAdjustmentRepositoryTest {
    private final AdjustmentId adjustmentId = new AdjustmentId(UUID.randomUUID());
    private final SkuId skuId = new SkuId(UUID.randomUUID());
    private final Instant occurredAt = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement = Mockito.mock(JdbcClient.StatementSpec.class);
    private final JdbcClient.MappedQuerySpec<InventoryAdjustment> query = Mockito.mock();
    private final DataSource dataSource = Mockito.mock(DataSource.class);
    private final JdbcInventoryAdjustmentRepository repository = new JdbcInventoryAdjustmentRepository(jdbcClient, dataSource);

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

    @Test
    @DisplayName("書込みTX内で全調整属性を追記し元のDomainを返す")
    void appendsAdjustment() throws SQLException {
        // Given
        InventoryAdjustment adjustment = adjustment();
        Connection connection = Mockito.mock(Connection.class);
        Mockito.when(dataSource.getConnection()).thenReturn(connection);
        Mockito.when(connection.getAutoCommit()).thenReturn(true);
        TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));
        stubInsert(1);

        // When
        InventoryAdjustment saved = transaction.execute(status -> repository.save(adjustment));

        // Then
        Assertions.assertThat(saved).isSameAs(adjustment);
        Mockito.verify(jdbcClient).sql(Mockito.contains("INSERT INTO inventory.inventory_adjustments"));
        Mockito.verify(statement).param("adjustmentId", adjustmentId.value());
        Mockito.verify(statement).param("skuId", skuId.value());
        Mockito.verify(statement).param("delta", adjustment.delta());
        Mockito.verify(statement).param("resultingOnHand", adjustment.resultingOnHand());
        Mockito.verify(statement).param("kind", adjustment.kind().name());
        Mockito.verify(statement).param("reasonCode", adjustment.reasonCode());
        Mockito.verify(statement).param("actorRef", adjustment.actorRef());
        Mockito.verify(statement).param("occurredAt", occurredAt.atOffset(ZoneOffset.UTC));
        Mockito.verify(statement).update();
        Mockito.verifyNoMoreInteractions(jdbcClient, statement);
    }

    @Test
    @DisplayName("追記件数が1件でない場合は成功結果を返さない")
    void rejectsUnexpectedInsertCount() throws SQLException {
        // Given
        InventoryAdjustment adjustment = adjustment();
        Connection connection = Mockito.mock(Connection.class);
        Mockito.when(dataSource.getConnection()).thenReturn(connection);
        Mockito.when(connection.getAutoCommit()).thenReturn(true);
        TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));
        stubInsert(0);

        // When・Then
        Assertions.assertThatThrownBy(() -> transaction.execute(status -> repository.save(adjustment)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Unexpected inventory adjustment row count");
    }

    @Test
    @DisplayName("トランザクション外の追記をSQL実行前に拒否する")
    void rejectsMissingWriteTransaction() {
        // Given
        InventoryAdjustment adjustment = adjustment();

        // When・Then
        Assertions.assertThatThrownBy(() -> repository.save(adjustment))
                .isInstanceOf(IllegalStateException.class);
        Mockito.verifyNoInteractions(jdbcClient);
    }

    private InventoryAdjustment adjustment() {
        return new InventoryAdjustment(adjustmentId, skuId, 10, 20,
                InventoryAdjustmentKind.RECEIPT, "reason", "actor", occurredAt);
    }

    private void stubInsert(int insertedRows) {
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.param(Mockito.anyString(), Mockito.any())).thenReturn(statement);
        Mockito.when(statement.update()).thenReturn(insertedRows);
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
