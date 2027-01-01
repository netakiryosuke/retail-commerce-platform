package com.netakiryosuke.ec.domain.valueobject;

public enum PointReservationDecision {
    NOT_REQUIRED,
    RESERVATION_ALLOWED,
    NON_ACCEPTANCE_DECIDED,
    ORDER_ACCEPTED,
    ORDER_CANCELLATION_DECIDED;

    public boolean permitsNewReservation() {
        return this == RESERVATION_ALLOWED;
    }

    public boolean permitsNonAcceptanceRelease() {
        return this == NON_ACCEPTANCE_DECIDED;
    }

    public boolean permitsOrderCancellationRelease() {
        return this == ORDER_CANCELLATION_DECIDED;
    }

    public PointReservationDecision decideNonAcceptanceForPointReservation() {
        if (this != RESERVATION_ALLOWED) {
            throw new IllegalStateException("Point reservation non-acceptance cannot be decided");
        }
        return NON_ACCEPTANCE_DECIDED;
    }

    public PointReservationDecision decideOrderAcceptanceForPointReservation() {
        if (this != RESERVATION_ALLOWED) {
            throw new IllegalStateException("Point reservation order acceptance cannot be decided");
        }
        return ORDER_ACCEPTED;
    }

    public PointReservationDecision decideOrderCancellationForPointReservation() {
        if (this != ORDER_ACCEPTED) {
            throw new IllegalStateException("Point reservation order cancellation cannot be decided");
        }
        return ORDER_CANCELLATION_DECIDED;
    }
}
