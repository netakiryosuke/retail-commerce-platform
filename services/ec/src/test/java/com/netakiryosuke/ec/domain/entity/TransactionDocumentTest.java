package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.valueobject.DocumentContentFingerprint;
import com.netakiryosuke.ec.domain.valueobject.ReceiptSnapshot;
import com.netakiryosuke.ec.domain.valueobject.ShipmentEarnRule;
import com.netakiryosuke.ec.domain.valueobject.ShipmentLineTax;
import com.netakiryosuke.ec.domain.valueobject.ShipmentTaxableLine;
import com.netakiryosuke.ec.domain.valueobject.TransactionDocumentKind;
import com.netakiryosuke.ec.domain.valueobject.TransactionDocumentSource;
import com.netakiryosuke.ec.domain.valueobject.TransactionDocumentState;
import com.netakiryosuke.ec.test.support.ShipmentFixtures;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TransactionDocumentTest {
    private static final Instant ISSUED_AT = Instant.parse("2027-01-01T00:01:00Z");
    private static final LocalDate RETENTION = LocalDate.of(2035, 1, 1);
    private static final byte[] CONTENT = {1, 2, 3};

    @Test
    @DisplayName("失敗後も同一番号・同一スナップショット・同一キーで発行を確定する")
    void retainsFrozenIdentityDuringRetry() {
        // Given
        TransactionDocument pending = prepareReceipt();
        DocumentContentFingerprint fingerprint = DocumentContentFingerprint.fromBytes(CONTENT);
        // When
        TransactionDocument failed = pending.markFailed();
        TransactionDocument ready = failed.markReady(fingerprint, fingerprint, ISSUED_AT.plusSeconds(1));
        // Then
        Assertions.assertThat(pending.state()).isEqualTo(TransactionDocumentState.PENDING);
        Assertions.assertThat(failed.state()).isEqualTo(TransactionDocumentState.FAILED);
        Assertions.assertThat(ready.state()).isEqualTo(TransactionDocumentState.READY);
        Assertions.assertThat(ready.id()).isEqualTo(pending.id());
        Assertions.assertThat(ready.source()).isEqualTo(pending.source());
        Assertions.assertThat(ready.documentNumber()).isEqualTo(pending.documentNumber());
        Assertions.assertThat(ready.storageKey()).isEqualTo(pending.storageKey());
        Assertions.assertThat(ready.frozenPayload()).isEqualTo(pending.frozenPayload());
        Assertions.assertThat(ready.sourceVersion()).isEqualTo(pending.sourceVersion());
        Assertions.assertThat(ready.retentionUntil()).isEqualTo(RETENTION);
        Assertions.assertThat(ready.matchesOriginal(CONTENT)).isTrue();
        Assertions.assertThat(pending.matchesOriginal(CONTENT)).isFalse();
        Assertions.assertThat(ready.matchesOriginal(new byte[]{1, 2, 4})).isFalse();
    }

    @Test
    @DisplayName("再送では原本のハッシュと発行日時を変更せず、内容相違や失敗への書換を拒否する")
    void rejectsReadyRewrite() {
        // Given
        DocumentContentFingerprint fingerprint = DocumentContentFingerprint.fromBytes(CONTENT);
        TransactionDocument ready = prepareReceipt().markReady(fingerprint, fingerprint, ISSUED_AT.plusSeconds(1));
        // When・Then
        Assertions.assertThat(ready.markReady(fingerprint, fingerprint, ISSUED_AT.plusSeconds(20))).isEqualTo(ready);
        DocumentContentFingerprint otherFingerprint = DocumentContentFingerprint.fromBytes(new byte[]{1, 2, 4});
        Assertions.assertThatIllegalStateException().isThrownBy(() -> ready.markReady(
                otherFingerprint, otherFingerprint, ISSUED_AT.plusSeconds(20)));
        Assertions.assertThatIllegalStateException().isThrownBy(ready::markFailed);
    }

    @Test
    @DisplayName("READYへの原本情報欠損と、別注文・別キーの復元を拒否する")
    void rejectsInvalidRestoration() {
        // Given
        TransactionDocument pending = prepareReceipt();
        // When・Then
        DocumentContentFingerprint fingerprint = DocumentContentFingerprint.fromBytes(CONTENT);
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> pending.markReady(null, null, ISSUED_AT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> pending.markReady(fingerprint,
                DocumentContentFingerprint.fromBytes(new byte[]{1, 2, 4}), ISSUED_AT));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> pending.markReady(
                fingerprint, fingerprint, ISSUED_AT.minusSeconds(1)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new TransactionDocument(
                pending.id(), pending.documentNumber(), new TransactionDocumentSource(ShipmentFixtures.id(99),
                null, TransactionDocumentKind.ORIGINAL_RECEIPT), pending.frozenPayload(), pending.state(),
                pending.storageKey(), null, null, RETENTION));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() -> new TransactionDocument(
                pending.id(), pending.documentNumber(), pending.source(), pending.frozenPayload(), pending.state(),
                "receipts/other.pdf", null, null, RETENTION));
    }

    private TransactionDocument prepareReceipt() {
        Order order = ShipmentFixtures.order(100, 100, 0);
        Shipment pending = Shipment.start(ShipmentFixtures.id(20), order, "staff");
        ShipmentLine line = new ShipmentLine(pending.id(), order.lines().getFirst(),
                new ShipmentLineTax(new ShipmentTaxableLine(ShipmentFixtures.id(21), 0, 100), 0), 0);
        Shipment confirmed = pending.confirm(order, ShipmentFixtures.id(22), order.acceptedAt(),
                LocalDate.of(2027, 1, 1), List.of(line), new ShipmentEarnRule("rule", 100, 1), 0);
        return TransactionDocument.prepare(ShipmentFixtures.id(30), "R-DEMO-001",
                ReceiptSnapshot.fromShipment(confirmed, ISSUED_AT, "デモ販売者", null, "template-v1", "font-v1"),
                RETENTION);
    }
}
