package com.netakiryosuke.productmaster.domain.service;

public final class ConflictingEffectiveSkuCostsException extends RuntimeException {
    public ConflictingEffectiveSkuCostsException() {
        super("Effective cost versions are inconsistent");
    }
}
