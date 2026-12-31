package com.netakiryosuke.productmaster.application.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface MutationRecordStore {
    boolean tryInsert(IdempotencyRecord record);

    Optional<IdempotencyRecord> lookupForUpdate(MutationScope scope);

    void finalizeExpiry(MutationScope scope, Instant expiresAt);

    void append(MasterAudit audit);

    record MutationScope(String actorScopeHash, String operation, String keyHash) {
        private static final Set<String> OPERATIONS = Set.of(
                "createProduct", "updateProduct", "retireProduct", "createSku", "updateSku", "retireSku",
                "createBrand", "updateBrand", "retireBrand", "createProductCategory", "updateProductCategory",
                "retireProductCategory", "createTaxClassification", "updateTaxClassification", "retireTaxClassification",
                "createTaxRate", "updateTaxRate", "createSkuCost", "updateSkuCost", "receiveProductImport", "importProducts");

        public MutationScope {
            if (!isDigest(actorScopeHash) || operation == null || !OPERATIONS.contains(operation) || !isDigest(keyHash)) {
                throw new IllegalArgumentException("Invalid mutation scope");
            }
        }

        private boolean isCsv() {
            return Objects.equals(operation, "receiveProductImport") || Objects.equals(operation, "importProducts");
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
            if (!isDigest(requestDigest) || (scope.isCsv() ? digestKeyVersion != null
                    : digestKeyVersion == null || !digestKeyVersion.matches("[A-Za-z0-9_-]{1,64}"))) {
                throw new IllegalArgumentException("Invalid mutation digest");
            }
        }

        @Override
        public String toString() {
            return "IdempotencyRecord[redacted]";
        }
    }

    record MasterAudit(UUID id, String resourceType, UUID resourceId, long version, String actorRef,
                       String action, String reasonCode, Instant occurredAt) {
        private static final Set<String> RESOURCE_TYPES = Set.of("PRODUCT", "SKU", "BRAND", "PRODUCT_CATEGORY",
                "TAX_CLASSIFICATION", "TAX_RATE", "SKU_COST");
        private static final Set<String> ACTIONS = Set.of("CREATED", "UPDATED", "RETIRED");

        public MasterAudit {
            if (id == null || id.version() != 7 || resourceId == null || version < 0 || occurredAt == null
                    || resourceType == null || !RESOURCE_TYPES.contains(resourceType)
                    || action == null || !ACTIONS.contains(action)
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
