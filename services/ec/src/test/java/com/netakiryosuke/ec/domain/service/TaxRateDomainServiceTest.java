package com.netakiryosuke.ec.domain.service;

import com.netakiryosuke.ec.domain.entity.EcPrice;
import com.netakiryosuke.ec.domain.entity.TaxRate;
import com.netakiryosuke.ec.domain.valueobject.PriceType;
import com.netakiryosuke.ec.domain.valueobject.SalesForm;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TaxRateDomainServiceTest {
    private static final UUID CLASSIFICATION = UUID.randomUUID();
    private static final Instant BOUNDARY = Instant.parse("2027-03-31T15:00:00Z");
    private static final LocalDate CHANGE_DATE = LocalDate.of(2027, 4, 1);
    private final TaxRateDomainService service = new TaxRateDomainService();

    @Test
    @DisplayName("JSTの日付境界で通常配送の有効税率のみを選び、内税と外税の参考価格を計算する")
    void selectsDeliveryRateAtJapaneseBusinessDate() {
        // Given
        TaxRate oldRate = rate(CLASSIFICATION, SalesForm.DELIVERY, 800, CHANGE_DATE.minusYears(1), CHANGE_DATE);
        TaxRate newRate = rate(CLASSIFICATION, SalesForm.DELIVERY, 100, CHANGE_DATE, null);
        TaxRate unrelatedRate = rate(UUID.randomUUID(), SalesForm.DELIVERY, 1000, CHANGE_DATE, null);
        TaxRate dineInRate = rate(CLASSIFICATION, SalesForm.DINE_IN, 1000, CHANGE_DATE, null);
        List<TaxRate> rates = List.of(oldRate, newRate, unrelatedRate, dineInRate);
        EcPrice inclusivePrice = price(1080, PriceType.INCLUSIVE);
        EcPrice exclusivePrice = price(1000, PriceType.EXCLUSIVE);

        // When
        TaxRate before = service.resolveDeliveryRate(CLASSIFICATION, BOUNDARY.minusNanos(1), rates);
        TaxRate after = service.resolveDeliveryRate(CLASSIFICATION, BOUNDARY, rates);

        // Then
        Assertions.assertThat(before).isEqualTo(oldRate);
        Assertions.assertThat(after).isEqualTo(newRate);
        Assertions.assertThat(inclusivePrice.unroundedReferenceTaxIncludedYen(before.rateBps()))
                .isEqualByComparingTo(BigDecimal.valueOf(1080));
        Assertions.assertThat(inclusivePrice.unroundedReferenceTaxIncludedYen(after.rateBps()))
                .isEqualByComparingTo(BigDecimal.valueOf(1080));
        Assertions.assertThat(exclusivePrice.unroundedReferenceTaxIncludedYen(before.rateBps()))
                .isEqualByComparingTo(BigDecimal.valueOf(1080));
        Assertions.assertThat(exclusivePrice.unroundedReferenceTaxIncludedYen(after.rateBps()))
                .isEqualByComparingTo(BigDecimal.valueOf(1010));
    }

    @Test
    @DisplayName("通常配送税率の欠損と重複は率が一致していても拒否する")
    void rejectsMissingAndAmbiguousRates() {
        // Given
        TaxRate one = rate(CLASSIFICATION, SalesForm.DELIVERY, 100, CHANGE_DATE, null);
        TaxRate duplicate = rate(CLASSIFICATION, SalesForm.DELIVERY, 100, CHANGE_DATE, null);
        TaxRate expired = rate(CLASSIFICATION, SalesForm.DELIVERY, 800, CHANGE_DATE.minusYears(1), CHANGE_DATE);

        // When・Then
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                service.resolveDeliveryRate(CLASSIFICATION, BOUNDARY, List.of(expired)));
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                service.resolveDeliveryRate(CLASSIFICATION, BOUNDARY, List.of(one, duplicate)));
    }

    private TaxRate rate(UUID classificationId, SalesForm salesForm, int rateBps, LocalDate from, LocalDate to) {
        return new TaxRate(UUID.randomUUID(), classificationId, salesForm, rateBps, from, to, 0, BOUNDARY);
    }

    private EcPrice price(long amount, PriceType priceType) {
        return new EcPrice(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), amount, priceType,
                BOUNDARY.minusSeconds(10), null, 0);
    }
}
