package com.netakiryosuke.point.domain.valueobject;

public enum PointOperationKind {
    ORDER_SHIPPED("OrderShipped"),
    RETURN_REFUNDED("ReturnRefunded"),
    RESERVE("reserve");

    private final String eventName;

    PointOperationKind(String eventName) {
        this.eventName = eventName;
    }

    public String eventName() {
        return eventName;
    }
}
