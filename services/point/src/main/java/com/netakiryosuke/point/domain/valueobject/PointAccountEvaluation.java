package com.netakiryosuke.point.domain.valueobject;

import com.netakiryosuke.point.domain.entity.PointAccount;
import com.netakiryosuke.point.domain.entity.PointValidityPeriod;
import com.netakiryosuke.point.domain.validation.DomainValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

public record PointAccountEvaluation(
        @NotNull
        @Valid
        PointAccount account,
        @NotNull
        Instant evaluatedAt,
        boolean memberCanRedeem) {

    public PointAccountEvaluation(PointAccount account, Instant evaluatedAt, boolean memberCanRedeem) {
        this.account = account;
        this.evaluatedAt = evaluatedAt;
        this.memberCanRedeem = memberCanRedeem;
        DomainValidator.validate(this);
    }

    public long available() {
        return account.availableAt(evaluatedAt, memberCanRedeem);
    }

    public LocalDate validThrough() {
        if (account.currentEpoch() == null) {
            return null;
        }
        return validityPeriods().getLast().validThrough();
    }

    public List<PointValidityPeriod> validityPeriods() {
        return account.validityPeriods().stream().sorted(Comparator.comparingLong(PointValidityPeriod::epoch)).toList();
    }

    @Override
    public String toString() {
        return "PointAccountEvaluation[redacted]";
    }
}
