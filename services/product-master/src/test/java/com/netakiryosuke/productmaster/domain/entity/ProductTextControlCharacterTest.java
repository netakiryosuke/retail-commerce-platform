package com.netakiryosuke.productmaster.domain.entity;

import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPrice;
import com.netakiryosuke.productmaster.domain.valueobject.StandardPriceType;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProductTextControlCharacterTest {
    private static final UUID PRODUCT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID BRAND_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID CATEGORY_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID TAX_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID SKU_ID = UUID.fromString("55555555-5555-4555-8555-555555555555");
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final StandardPrice PRICE = new StandardPrice(1000, StandardPriceType.INCLUSIVE);

    @Test
    @DisplayName("新規と廃止済み復元の全11属性で全Cc65文字を位置にかかわらず拒否する")
    void rejectsAllControlCharactersInConstructionAndRestore() {
        // Given
        List<Attribute> initial = attributes(MasterStatus.ACTIVE, 0);
        List<Attribute> restored = attributes(MasterStatus.RETIRED, 3);
        int[] controls = controls();

        // When・Then
        Assertions.assertThat(initial).hasSize(11);
        Assertions.assertThat(restored).hasSize(11);
        Assertions.assertThat(controls).hasSize(65);
        for (int codePoint : controls) {
            String control = Character.toString(codePoint);
            for (String value : List.of(control + "AB", "A" + control + "B", "AB" + control)) {
                rejects(initial, value, codePoint);
                rejects(restored, value, codePoint);
            }
        }
    }

    @Test
    @DisplayName("空白・Cf・補助文字・結合文字や全半角差の有効値を全属性で無変換保持する")
    void preservesPermittedValues() {
        // Given
        List<Attribute> initial = attributes(MasterStatus.ACTIVE, 0);
        List<String> values = List.of(" A B ", "A~B", "A\u00A0B", "A\u200DB", "A\uFEFFB",
                "🛍", "é", "e\u0301", "S", "s", "Ｓ");

        // When・Then
        for (Attribute attribute : initial) {
            for (String value : values) {
                Assertions.assertThat(attribute.construct().apply(value)).as(attribute.name()).isEqualTo(value);
            }
        }
    }

    @Test
    @DisplayName("既存のコードポイント長・不正Unicode・必須値と色サイズのNULL契約を保持する")
    void preservesExistingTextConstraints() {
        // Given
        List<Attribute> initial = attributes(MasterStatus.ACTIVE, 0);

        // When・Then
        for (Attribute attribute : initial) {
            String boundary = "𠮷".repeat(attribute.maxLength());
            Assertions.assertThat(attribute.construct().apply(boundary)).as(attribute.name()).isEqualTo(boundary);
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .as(attribute.name()).isThrownBy(() -> attribute.construct().apply(boundary + "𠮷"));
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .as(attribute.name()).isThrownBy(() -> attribute.construct().apply("\uD800"));
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .as(attribute.name()).isThrownBy(() -> attribute.construct().apply(""));
            if (attribute.nullable()) {
                Assertions.assertThat(attribute.construct().apply(null)).as(attribute.name()).isNull();
                Assertions.assertThat(attribute.construct().apply(" ")).as(attribute.name()).isEqualTo(" ");
            } else {
                Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                        .as(attribute.name()).isThrownBy(() -> attribute.construct().apply(null));
                Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                        .as(attribute.name()).isThrownBy(() -> attribute.construct().apply(" "));
            }
        }
    }

    @Test
    @DisplayName("名称更新で制御文字を拒否し、既存の有効オブジェクト・版を変更しない")
    void rejectsInvalidNameUpdates() {
        // Given
        Brand brand = new Brand(BRAND_ID, "B", "ブランド", MasterStatus.ACTIVE, 3, NOW);
        ProductCategory category = new ProductCategory(CATEGORY_ID, "C", "分類", null, MasterStatus.ACTIVE, 3, NOW);
        TaxClassification tax = new TaxClassification(TAX_ID, "T", "税分類", MasterStatus.ACTIVE, 3, NOW);
        Product product = product("P", "商品", MasterStatus.ACTIVE, 3);
        String invalid = "商品\t";

        // When・Then
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> brand.update(invalid, NOW));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> category.update(invalid, null, NOW));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> tax.update(invalid, NOW));
        Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                .isThrownBy(() -> product.update(invalid, BRAND_ID, CATEGORY_ID, NOW));
        Assertions.assertThat(brand.name()).isEqualTo("ブランド");
        Assertions.assertThat(category.name()).isEqualTo("分類");
        Assertions.assertThat(tax.name()).isEqualTo("税分類");
        Assertions.assertThat(product.name()).isEqualTo("商品");
        Assertions.assertThat(List.of(brand.version(), category.version(), tax.version(), product.version()))
                .containsOnly(3L);
    }

    @Test
    @DisplayName("JANは既存ASCII数字規則で全Ccを拒否し先頭ゼロとNULLを維持する")
    void preservesJanAsciiRule() {
        // Given
        int[] controls = controls();

        // When・Then
        for (int codePoint : controls) {
            String control = Character.toString(codePoint);
            for (String jan : List.of(control + "1234565", "0123" + control + "565", "0123456" + control)) {
                Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                        .isThrownBy(() -> sku("S", jan, null, null, MasterStatus.ACTIVE, 0));
            }
        }
        Assertions.assertThat(sku("S", "01234565", null, null, MasterStatus.ACTIVE, 0).jan()).isEqualTo("01234565");
        Assertions.assertThat(sku("S", null, null, null, MasterStatus.ACTIVE, 0).jan()).isNull();
    }

    private List<Attribute> attributes(MasterStatus status, long version) {
        return List.of(
                new Attribute("Brand.code", 64, false,
                        value -> new Brand(BRAND_ID, value, "名称", status, version, NOW).code()),
                new Attribute("Brand.name", 100, false,
                        value -> new Brand(BRAND_ID, "B", value, status, version, NOW).name()),
                new Attribute("ProductCategory.code", 64, false,
                        value -> new ProductCategory(CATEGORY_ID, value, "名称", null, status, version, NOW).code()),
                new Attribute("ProductCategory.name", 100, false,
                        value -> new ProductCategory(CATEGORY_ID, "C", value, null, status, version, NOW).name()),
                new Attribute("TaxClassification.code", 64, false,
                        value -> new TaxClassification(TAX_ID, value, "名称", status, version, NOW).code()),
                new Attribute("TaxClassification.name", 100, false,
                        value -> new TaxClassification(TAX_ID, "T", value, status, version, NOW).name()),
                new Attribute("Product.code", 64, false, value -> product(value, "名称", status, version).code()),
                new Attribute("Product.name", 200, false, value -> product("P", value, status, version).name()),
                new Attribute("Sku.code", 64, false, value -> sku(value, null, null, null, status, version).code()),
                new Attribute("Sku.color", 64, true, value -> sku("S", null, value, null, status, version).color()),
                new Attribute("Sku.size", 64, true, value -> sku("S", null, null, value, status, version).size()));
    }

    private Product product(String code, String name, MasterStatus status, long version) {
        return new Product(PRODUCT_ID, code, name, BRAND_ID, CATEGORY_ID, status, version, NOW,
                List.of(sku("S", null, null, null, status, version)));
    }

    private Sku sku(String code, String jan, String color, String size, MasterStatus status, long version) {
        return new Sku(SKU_ID, PRODUCT_ID, code, jan, color, size, TAX_ID, PRICE, true, true, status, version, NOW);
    }

    private int[] controls() {
        return IntStream.concat(IntStream.rangeClosed(0, 0x1F), IntStream.rangeClosed(0x7F, 0x9F)).toArray();
    }

    private void rejects(List<Attribute> attributes, String value, int codePoint) {
        for (Attribute attribute : attributes) {
            Assertions.assertThatExceptionOfType(ConstraintViolationException.class)
                    .as("%s U+%04X", attribute.name(), codePoint)
                    .isThrownBy(() -> attribute.construct().apply(value))
                    .withMessage("Invalid domain state");
        }
    }

    private record Attribute(String name, int maxLength, boolean nullable, Function<String, String> construct) {
    }
}
