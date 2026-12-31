package com.netakiryosuke.productmaster.application.service;

import com.netakiryosuke.productmaster.domain.entity.SkuCost;
import com.netakiryosuke.productmaster.domain.repository.SkuCostRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

class SkuCostApplicationServiceTest {
    private static final UUID SKU_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID OLD_COST_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID NEW_COST_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant FUTURE = Instant.parse("2027-02-01T00:00:00Z");
    private final SkuCostRepository costRepository = Mockito.mock(SkuCostRepository.class);
    private final SkuCostApplicationService service = new SkuCostApplicationService(
            costRepository, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    @DisplayName("原価改定はSKUロック下で直前のOPEN版を閉じ、その後に新規版を登録する")
    void closesPredecessorBeforeRegisteringFutureCost() {
        SkuCost current = new SkuCost(OLD_COST_ID, SKU_ID, 600, NOW, null, 0, NOW);
        SkuCost next = new SkuCost(NEW_COST_ID, SKU_ID, 800, FUTURE, null, 0, NOW);
        Mockito.when(costRepository.findBySkuIdForUpdate(SKU_ID)).thenReturn(List.of(current));

        SkuCost registered = service.register(next);

        InOrder order = Mockito.inOrder(costRepository);
        order.verify(costRepository).findBySkuIdForUpdate(SKU_ID);
        order.verify(costRepository).update(current.closeForSuccessor(FUTURE, NOW), 0);
        order.verify(costRepository).insert(registered);
        Assertions.assertThat(registered.id()).isEqualTo(NEW_COST_ID);
    }

    @Test
    @DisplayName("開始済み版はAPI候補から単価を置換できない")
    void rejectsUpdateOfEffectiveCost() {
        SkuCost current = new SkuCost(OLD_COST_ID, SKU_ID, 600, NOW, null, 0, NOW);
        Mockito.when(costRepository.findBySkuIdForUpdate(SKU_ID)).thenReturn(List.of(current));
        SkuCost candidate = new SkuCost(OLD_COST_ID, SKU_ID, 800, FUTURE, null, 0, NOW);

        Assertions.assertThatThrownBy(() -> service.updateFuture(candidate, 0))
                .isInstanceOf(IllegalStateException.class);
        Mockito.verify(costRepository, Mockito.never()).update(Mockito.any(SkuCost.class), Mockito.anyLong());
    }
}
