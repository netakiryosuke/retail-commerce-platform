package com.netakiryosuke.productmaster.domain.service;

public final class MissingEffectiveSkuCostsException extends RuntimeException {
    public MissingEffectiveSkuCostsException() {
        super("Effective cost versions are incomplete");
    }
}
