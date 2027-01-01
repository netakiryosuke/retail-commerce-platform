package com.netakiryosuke.ec.domain.service;

import com.netakiryosuke.ec.domain.valueobject.ShipmentLineTax;
import com.netakiryosuke.ec.domain.valueobject.ShipmentTaxableLine;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipmentTaxDomainServiceTest {
    private static final long MAX_AMOUNT = 9_007_199_254_740_991L;
    private final ShipmentTaxDomainService service = new ShipmentTaxDomainService();

    @Test
    @DisplayName("内外税混在の固定税込311円を税率別に一度丸める")
    void allocatesMixedRates() {
        // Given
        ShipmentTaxableLine inclusive = line(1, 100, 100);
        ShipmentTaxableLine exclusive = line(2, 101, 100);
        ShipmentTaxableLine standard = line(3, 110, 1000);

        // When
        List<ShipmentLineTax> taxes = service.allocateTaxes(List.of(inclusive, exclusive, standard));

        // Then
        Assertions.assertThat(taxes).containsExactly(new ShipmentLineTax(inclusive, 0),
                new ShipmentLineTax(exclusive, 1), new ShipmentLineTax(standard, 10));
        Assertions.assertThat(taxes.stream().mapToLong(ShipmentLineTax::netAmount).sum()).isEqualTo(300);
    }

    @Test
    @DisplayName("同率同端数でも明細ID順で決まり入力順と付加情報に依存しない")
    void breaksRemainderTiesDeterministically() {
        // Given
        ShipmentTaxableLine first = line(1, 100, 100);
        ShipmentTaxableLine second = line(2, 100, 100);
        ShipmentTaxableLine third = line(3, 1, 0);

        // When・Then
        List<ShipmentLineTax> expected = List.of(new ShipmentLineTax(first, 1),
                new ShipmentLineTax(second, 0), new ShipmentLineTax(third, 0));
        Assertions.assertThat(service.allocateTaxes(List.of(second, third, first))).isEqualTo(expected);
        Assertions.assertThat(service.allocateTaxes(List.of(first, second, third))).isEqualTo(expected);
    }

    @Test
    @DisplayName("ポイント値引後の課税額と送料を合計して税率別額と明細額を一致させる")
    void includesShippingAndDiscountedCharge() {
        // Given
        ShipmentTaxableLine reduced = line(1, 972, 800);
        ShipmentTaxableLine standard = line(2, 990, 1000);
        ShipmentTaxableLine shipping = line(3, 301, 1000);

        // When
        List<ShipmentLineTax> taxes = service.allocateTaxes(List.of(reduced, standard, shipping));

        // Then
        Assertions.assertThat(taxes).containsExactly(new ShipmentLineTax(reduced, 72),
                new ShipmentLineTax(standard, 90), new ShipmentLineTax(shipping, 27));
        Assertions.assertThat(taxes.stream().mapToLong(ShipmentLineTax::netAmount).sum()).isEqualTo(2074);
    }

    @Test
    @DisplayName("全額値引後のゼロ円明細と請求合計の上限を正確に処理する")
    void handlesZeroAndMaximumCharge() {
        // Given
        ShipmentTaxableLine zero = line(1, 0, 1000);
        ShipmentTaxableLine maximum = line(2, MAX_AMOUNT, 10000);

        // When・Then
        Assertions.assertThat(service.allocateTaxes(List.of(zero)))
                .containsExactly(new ShipmentLineTax(zero, 0));
        Assertions.assertThat(service.allocateTaxes(List.of(zero, maximum)))
                .containsExactly(new ShipmentLineTax(zero, 0), new ShipmentLineTax(maximum, 4_503_599_627_370_495L));
    }

    @Test
    @DisplayName("税率間の端数を混算せず最大剰余順に複数円を配る")
    void allocatesMultipleRemaindersWithinRate() {
        // Given
        ShipmentTaxableLine smallest = line(1, 5, 1000);
        ShipmentTaxableLine largest = line(2, 10, 1000);
        ShipmentTaxableLine middle = line(3, 9, 1000);
        ShipmentTaxableLine reduced = line(4, 100, 100);

        // When・Then
        Assertions.assertThat(service.allocateTaxes(List.of(smallest, largest, middle, reduced)))
                .containsExactly(new ShipmentLineTax(smallest, 0), new ShipmentLineTax(largest, 1),
                        new ShipmentLineTax(middle, 1), new ShipmentLineTax(reduced, 0));
    }

    @Test
    @DisplayName("重複明細・null・空集合と請求合計の上限超過を拒否する")
    void rejectsIncompleteOrExcessiveInputs() {
        // Given
        ShipmentTaxableLine first = line(1, MAX_AMOUNT, 800);

        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> service.allocateTaxes(List.of()));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> service.allocateTaxes(Arrays.asList(first, null)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> service.allocateTaxes(List.of(first, line(1, 0, 1000))));
        Assertions.assertThatIllegalArgumentException().isThrownBy(
                () -> service.allocateTaxes(List.of(first, line(2, 1, 1000))));
    }

    private ShipmentTaxableLine line(long id, long chargeAmount, int taxRateBps) {
        return new ShipmentTaxableLine(new UUID(0, id), chargeAmount, taxRateBps);
    }
}
