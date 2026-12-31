package com.netakiryosuke.productmaster.application.service;

class EffectiveSkuCostConflictException extends RuntimeException {
    EffectiveSkuCostConflictException() {
        super("Effective cost versions are inconsistent");
    }
}
