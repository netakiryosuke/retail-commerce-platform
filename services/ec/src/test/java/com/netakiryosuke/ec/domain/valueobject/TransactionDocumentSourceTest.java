package com.netakiryosuke.ec.domain.valueobject;

import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TransactionDocumentSourceTest {
    private static final UUID ORDER_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000001");
    private static final UUID RETURN_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000002");
    private static final UUID OTHER_RETURN_ID = UUID.fromString("0195f8ab-1234-7000-8000-000000000003");

    @Test
    @DisplayName("元領収書は元注文のみを文書の発行元として保持する")
    void identifiesOriginalReceiptByOrder() {
        // Given
        TransactionDocumentSource source = new TransactionDocumentSource(
                ORDER_ID, null, TransactionDocumentKind.ORIGINAL_RECEIPT);
        // When・Then
        Assertions.assertThat(source.orderId()).isEqualTo(ORDER_ID);
        Assertions.assertThat(source.returnId()).isNull();
        Assertions.assertThat(source.kind()).isEqualTo(TransactionDocumentKind.ORIGINAL_RECEIPT);
        Assertions.assertThat(source).isEqualTo(new TransactionDocumentSource(
                ORDER_ID, null, TransactionDocumentKind.ORIGINAL_RECEIPT));
    }

    @Test
    @DisplayName("同じ元注文の返金明細でも異なる返品参照を区別して保持する")
    void distinguishesRefundStatementsFromOriginalReceipt() {
        // Given
        TransactionDocumentSource receipt = new TransactionDocumentSource(
                ORDER_ID, null, TransactionDocumentKind.ORIGINAL_RECEIPT);
        TransactionDocumentSource refund = new TransactionDocumentSource(
                ORDER_ID, RETURN_ID, TransactionDocumentKind.REFUND_STATEMENT);
        // When・Then
        Assertions.assertThat(refund.orderId()).isEqualTo(ORDER_ID);
        Assertions.assertThat(refund.returnId()).isEqualTo(RETURN_ID);
        Assertions.assertThat(refund.kind()).isEqualTo(TransactionDocumentKind.REFUND_STATEMENT);
        Assertions.assertThat(refund).isEqualTo(new TransactionDocumentSource(
                ORDER_ID, RETURN_ID, TransactionDocumentKind.REFUND_STATEMENT));
        Assertions.assertThat(refund).isNotEqualTo(receipt)
                .isNotEqualTo(new TransactionDocumentSource(
                        ORDER_ID, OTHER_RETURN_ID, TransactionDocumentKind.REFUND_STATEMENT));
    }

    @Test
    @DisplayName("元領収書への返品参照と返金明細の返品参照欠損を拒否する")
    void rejectsKindAndSourceMismatch() {
        // Given
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new TransactionDocumentSource(
                ORDER_ID, RETURN_ID, TransactionDocumentKind.ORIGINAL_RECEIPT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new TransactionDocumentSource(
                ORDER_ID, null, TransactionDocumentKind.REFUND_STATEMENT));
    }

    @Test
    @DisplayName("文書の種類と元注文を欠いた発行元を拒否する")
    void rejectsMissingRequiredSource() {
        // Given
        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new TransactionDocumentSource(
                null, null, TransactionDocumentKind.ORIGINAL_RECEIPT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new TransactionDocumentSource(
                null, RETURN_ID, TransactionDocumentKind.REFUND_STATEMENT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new TransactionDocumentSource(
                ORDER_ID, null, null));
    }
}
