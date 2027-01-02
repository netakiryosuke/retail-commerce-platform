package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.validation.DomainValidator;
import com.netakiryosuke.point.domain.valueobject.PointAccountClosureState;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;

public record PointAccountClosure(
        @NotNull
        UUID requestId,
        @NotNull
        UUID memberId,
        @NotNull
        PointAccountClosureState state,
        @NotNull
        Instant updatedAt) {

    public PointAccountClosure(UUID requestId, UUID memberId, PointAccountClosureState state, Instant updatedAt) {
        this.requestId = requestId;
        this.memberId = memberId;
        this.state = state;
        this.updatedAt = updatedAt;
        DomainValidator.validate(this);
    }

    public static PointAccountClosure prepare(UUID requestId, UUID memberId, Instant now) {
        return new PointAccountClosure(requestId, memberId, PointAccountClosureState.PREPARED, now);
    }

    public PointAccountClosure commit(Instant now) {
        return transition(PointAccountClosureState.COMMITTED, now);
    }

    public PointAccountClosure abort(Instant now) {
        return transition(PointAccountClosureState.ABORTED, now);
    }

    private PointAccountClosure transition(PointAccountClosureState nextState, Instant now) {
        if (now == null) {
            throw new IllegalArgumentException("Missing point account closure time");
        }
        if (state == nextState) {
            return this;
        }
        if (state != PointAccountClosureState.PREPARED || now.isBefore(updatedAt)) {
            throw new IllegalStateException("Invalid point account closure transition");
        }
        return new PointAccountClosure(requestId, memberId, nextState, now);
    }

    @Override
    public String toString() {
        return "PointAccountClosure[redacted]";
    }
}
