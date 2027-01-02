package com.netakiryosuke.point.application.service;

public class PointTransactionNotFoundException extends RuntimeException {
    public PointTransactionNotFoundException() {
        super("Point transaction was not found");
    }
}
