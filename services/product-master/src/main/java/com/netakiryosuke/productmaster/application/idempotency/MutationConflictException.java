package com.netakiryosuke.productmaster.application.idempotency;

public class MutationConflictException extends RuntimeException {
    public MutationConflictException() {
        super("Mutation idempotency conflict");
    }
}
