package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.validation.DomainValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public record PointMutation(
        @NotNull
        PointAccount account,
        @NotNull
        List<@NotNull @Valid PointLedgerDelta> ledger) {

    public PointMutation(PointAccount account, List<PointLedgerDelta> ledger) {
        this.account = account;
        this.ledger = ledger == null ? null : Collections.unmodifiableList(new ArrayList<>(ledger));
        DomainValidator.validate(this);
    }
}
