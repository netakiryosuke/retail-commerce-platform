package com.netakiryosuke.productmaster.application.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public interface MutationRecordStore {
    boolean tryInsert(IdempotencyRecord record);

    Optional<IdempotencyRecord> lookupForUpdate(MutationScope scope);

    void finalizeExpiry(MutationScope scope, Instant expiresAt);

    void append(MasterAudit audit);

    enum Operation {
        CREATE_PRODUCT("createProduct"),
        UPDATE_PRODUCT("updateProduct"),
        RETIRE_PRODUCT("retireProduct"),
        CREATE_SKU("createSku"),
        UPDATE_SKU("updateSku"),
        RETIRE_SKU("retireSku"),
        CREATE_BRAND("createBrand"),
        UPDATE_BRAND("updateBrand"),
        RETIRE_BRAND("retireBrand"),
        CREATE_PRODUCT_CATEGORY("createProductCategory"),
        UPDATE_PRODUCT_CATEGORY("updateProductCategory"),
        RETIRE_PRODUCT_CATEGORY("retireProductCategory"),
        CREATE_TAX_CLASSIFICATION("createTaxClassification"),
        UPDATE_TAX_CLASSIFICATION("updateTaxClassification"),
        RETIRE_TAX_CLASSIFICATION("retireTaxClassification"),
        CREATE_TAX_RATE("createTaxRate"),
        UPDATE_TAX_RATE("updateTaxRate"),
        CREATE_SKU_COST("createSkuCost"),
        UPDATE_SKU_COST("updateSkuCost"),
        RECEIVE_PRODUCT_IMPORT("receiveProductImport"),
        IMPORT_PRODUCTS("importProducts");

        private final String storedValue;

        Operation(String storedValue) {
            this.storedValue = storedValue;
        }

        public String storedValue() {
            return storedValue;
        }

        public static Operation fromStoredValue(String storedValue) {
            for (Operation operation : values()) {
                if (Objects.equals(operation.storedValue, storedValue)) {
                    return operation;
                }
            }
            throw new IllegalArgumentException("Invalid stored mutation operation");
        }

        private boolean isCsv() {
            return this == RECEIVE_PRODUCT_IMPORT || this == IMPORT_PRODUCTS;
        }
    }

    enum ResourceType {
        PRODUCT, SKU, BRAND, PRODUCT_CATEGORY, TAX_CLASSIFICATION, TAX_RATE, SKU_COST
    }

    enum AuditAction {
        CREATED, UPDATED, RETIRED
    }

    record MutationScope(String actorScopeHash, Operation operation, String keyHash) {
        public MutationScope {
            if (!isDigest(actorScopeHash) || operation == null || !isDigest(keyHash)) {
                throw new IllegalArgumentException("Invalid mutation scope");
            }
        }

        @Override
        public String toString() {
            return "MutationScope[redacted]";
        }
    }

    record IdempotencyRecord(MutationScope scope, String requestDigest, String digestKeyVersion,
                             UUID resultId, Instant expiresAt) {
        public IdempotencyRecord {
            Objects.requireNonNull(scope, "Mutation scope required");
            Objects.requireNonNull(resultId, "Mutation result reference required");
            Objects.requireNonNull(expiresAt, "Mutation expiry required");
            if (!isDigest(requestDigest) || (scope.operation().isCsv() ? digestKeyVersion != null
                    : digestKeyVersion == null || !digestKeyVersion.matches("[A-Za-z0-9_-]{1,64}"))) {
                throw new IllegalArgumentException("Invalid mutation digest");
            }
        }

        @Override
        public String toString() {
            return "IdempotencyRecord[redacted]";
        }
    }

    record MasterAudit(UUID id, ResourceType resourceType, UUID resourceId, long version, String actorRef,
                       AuditAction action, String reasonCode, Instant occurredAt) {

        public MasterAudit {
            if (id == null || id.version() != 7 || id.variant() != 2 || resourceId == null || version < 0 || occurredAt == null
                    || resourceType == null || action == null
                    || !isBoundedText(actorRef, 200) || !isBoundedText(reasonCode, 64)) {
                throw new IllegalArgumentException("Invalid mutation audit");
            }
        }

        @Override
        public String toString() {
            return "MasterAudit[redacted]";
        }
    }

    private static boolean isDigest(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }

    private static boolean isBoundedText(String value, int maximum) {
        return value != null && !value.isEmpty() && value.codePointCount(0, value.length()) <= maximum
                && value.codePoints().noneMatch(codePoint -> codePoint == 0
                        || (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE));
    }
}
