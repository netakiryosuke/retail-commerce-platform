package com.netakiryosuke.ec.domain.entity;

import com.netakiryosuke.ec.domain.validation.DomainValidator;
import com.netakiryosuke.ec.domain.valueobject.MemberTradeGateState;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record MemberTradeGate(
        @NotNull
        UUID memberId,
        @NotNull
        MemberTradeGateState state,
        UUID activeClosureId,
        @PositiveOrZero
        @Max(9_007_199_254_740_991L)
        long version
) {
    public MemberTradeGate(UUID memberId, MemberTradeGateState state, UUID activeClosureId, long version) {
        this.memberId = memberId;
        this.state = state;
        this.activeClosureId = activeClosureId;
        this.version = version;
        DomainValidator.validate(this);
    }

    public boolean blocksNewPurchase() {
        return state != MemberTradeGateState.ACTIVE;
    }

    @Override
    public String toString() {
        return "MemberTradeGate[redacted]";
    }
}
