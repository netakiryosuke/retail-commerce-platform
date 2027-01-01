package com.netakiryosuke.productmaster.application.port;

import com.netakiryosuke.productmaster.application.port.MutationRecordStore.AuditAction;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.IdempotencyRecord;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.MasterAudit;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.MutationScope;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.Operation;
import com.netakiryosuke.productmaster.application.port.MutationRecordStore.ResourceType;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MutationRecordStoreTest {
    private static final String DIGEST = "a".repeat(64);
    private static final Instant EXPIRES_AT = Instant.parse("2027-04-01T00:00:00Z");

    @Test
    @DisplayName("個別操作の鍵版を保持し、CSVのみ鍵版なしを許可する")
    void acceptsApprovedDigestForms() {
        // Given
        MutationScope individualScope = new MutationScope(DIGEST, Operation.CREATE_SKU_COST, DIGEST);
        MutationScope csvScope = new MutationScope(DIGEST, Operation.IMPORT_PRODUCTS, DIGEST);
        UUID resultId = UUID.randomUUID();

        // When
        IdempotencyRecord individualRecord = new IdempotencyRecord(individualScope, DIGEST, "v1", resultId, EXPIRES_AT);
        IdempotencyRecord csvRecord = new IdempotencyRecord(csvScope, DIGEST, null, resultId, EXPIRES_AT);

        // Then
        Assertions.assertThat(individualRecord.digestKeyVersion()).isEqualTo("v1");
        Assertions.assertThat(csvRecord.digestKeyVersion()).isNull();
        Assertions.assertThat(individualRecord.resultId()).isEqualTo(resultId);
        Assertions.assertThat(individualRecord.expiresAt()).isEqualTo(EXPIRES_AT);
        Assertions.assertThat(individualRecord.toString()).doesNotContain(DIGEST);
        Assertions.assertThat(individualScope.toString()).doesNotContain(DIGEST);
    }

    @Test
    @DisplayName("未定義操作・不正digest・鍵版の取り違えを拒否する")
    void rejectsInvalidRecords() {
        // Given
        MutationScope individualScope = new MutationScope(DIGEST, Operation.UPDATE_SKU_COST, DIGEST);
        MutationScope csvScope = new MutationScope(DIGEST, Operation.RECEIVE_PRODUCT_IMPORT, DIGEST);
        UUID resultId = UUID.randomUUID();

        // When・Then
        Assertions.assertThatThrownBy(() -> Operation.fromStoredValue("unknown"))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new IdempotencyRecord(individualScope, DIGEST, null, resultId, EXPIRES_AT))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new IdempotencyRecord(csvScope, DIGEST, "v1", resultId, EXPIRES_AT))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new IdempotencyRecord(individualScope, "A".repeat(64), "v1", resultId, EXPIRES_AT))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new IdempotencyRecord(individualScope, DIGEST, "bad.version", resultId, EXPIRES_AT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("監査はUUIDv7と承認済み資源・操作・文字上限を保持し機微な識別子を表示しない")
    void validatesAudit() {
        // Given
        UUID auditId = UUID.fromString("019b6f10-3c00-7000-8000-000000000001");
        UUID resourceId = UUID.randomUUID();
        String actorRef = "staff-reference";
        String reasonCode = "理由".repeat(32);

        // When
        MasterAudit valid = new MasterAudit(auditId, ResourceType.SKU_COST, resourceId, 0, actorRef, AuditAction.CREATED, reasonCode, EXPIRES_AT);

        // Then
        Assertions.assertThat(valid.reasonCode()).isEqualTo(reasonCode);
        Assertions.assertThat(valid.toString()).doesNotContain(actorRef, reasonCode);
        Assertions.assertThatThrownBy(() -> new MasterAudit(UUID.randomUUID(), ResourceType.SKU_COST, resourceId, 0,
                actorRef, AuditAction.CREATED, reasonCode, EXPIRES_AT)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new MasterAudit(auditId, ResourceType.SKU_COST, resourceId, -1,
                actorRef, AuditAction.CREATED, reasonCode, EXPIRES_AT)).isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> new MasterAudit(auditId, ResourceType.SKU_COST, resourceId, 0,
                actorRef, AuditAction.CREATED, reasonCode + "a", EXPIRES_AT)).isInstanceOf(IllegalArgumentException.class);
    }
}
