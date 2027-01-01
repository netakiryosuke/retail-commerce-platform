package com.netakiryosuke.productmaster.application.service;

class EffectiveSkuCostConflictException extends RuntimeException {
    EffectiveSkuCostConflictException(Throwable cause) {
        super("Effective cost versions are inconsistent", cause);
    }
}
