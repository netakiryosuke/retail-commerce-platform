package com.netakiryosuke.inventory.infrastructure.repository;

import com.netakiryosuke.inventory.domain.entity.Inventory;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import com.netakiryosuke.inventory.infrastructure.dao.InventoryDao;
import com.netakiryosuke.inventory.infrastructure.dto.InventoryRow;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class JdbcInventoryRepositoryTest {
    private static final Instant UPDATED_AT = Instant.parse("2027-01-01T00:00:00.123456Z");
    private final SkuId skuId = new SkuId(UUID.randomUUID());
    private final InventoryDao dao = Mockito.mock(InventoryDao.class);
    private final JdbcInventoryRepository repository = new JdbcInventoryRepository(dao, Mockito.mock(DataSource.class));

    @Test
    @DisplayName("SKU IDで保存済み残高だけを未評価Entityに復元する")
    void restoresRawInventory() {
        // Given
        InventoryRow row = new InventoryRow(skuId.value(), 9L, 7L, UPDATED_AT.atOffset(ZoneOffset.UTC));
        Mockito.when(dao.selectById(skuId.value())).thenReturn(Optional.of(row));

        // When
        Inventory actual = repository.findById(skuId).orElseThrow();

        // Then
        Assertions.assertThat(actual).isEqualTo(new Inventory(skuId, 9, 7, UPDATED_AT));
        Assertions.assertThat(actual.evaluatedAt()).isNull();
        Assertions.assertThatIllegalStateException().isThrownBy(actual::effectiveReserved);
        Mockito.verify(dao).selectById(skuId.value());
        Mockito.verifyNoMoreInteractions(dao);
    }

    @Test
    @DisplayName("複数SKU IDを一括で取得し重複IDをまとめ、不明SKUを架空残高にしない")
    void restoresBatchWithoutInventingMissingSku() {
        // Given
        SkuId missing = new SkuId(UUID.randomUUID());
        InventoryRow row = new InventoryRow(skuId.value(), 0L, 0L, UPDATED_AT.atOffset(ZoneOffset.UTC));
        Mockito.when(dao.selectByIds(List.of(skuId.value(), missing.value()))).thenReturn(List.of(row));
        Mockito.when(dao.selectById(missing.value())).thenReturn(Optional.empty());

        // When
        List<Inventory> actual = repository.findByIds(List.of(skuId, missing, skuId));

        // Then
        Assertions.assertThat(actual).containsExactly(new Inventory(skuId, 0, 0, UPDATED_AT));
        Assertions.assertThat(repository.findById(missing)).isEmpty();
        Assertions.assertThat(repository.findByIds(List.of())).isEmpty();
        Mockito.verify(dao).selectByIds(List.of(skuId.value(), missing.value()));
        Mockito.verify(dao).selectById(missing.value());
        Mockito.verifyNoMoreInteractions(dao);
    }

    @Test
    @DisplayName("保存残高の必須数量欠損をゼロとして復元しない")
    void rejectsMissingStoredQuantity() {
        // Given
        InventoryRow row = new InventoryRow(skuId.value(), null, 7L, UPDATED_AT.atOffset(ZoneOffset.UTC));
        Mockito.when(dao.selectById(skuId.value())).thenReturn(Optional.of(row));

        // When・Then
        Assertions.assertThatNullPointerException().isThrownBy(() -> repository.findById(skuId));
    }
}
