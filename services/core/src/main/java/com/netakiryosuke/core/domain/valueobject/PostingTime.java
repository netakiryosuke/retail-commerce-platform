package com.netakiryosuke.core.domain.valueobject;

import com.netakiryosuke.core.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

public record PostingTime(
        @NotNull
        LocalDate businessDate,
        @NotNull
        Instant occurredAt,
        @NotNull
        Instant postedAt) {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Tokyo");

    public PostingTime(LocalDate businessDate, Instant occurredAt, Instant postedAt) {
        this.businessDate = businessDate;
        this.occurredAt = occurredAt;
        this.postedAt = postedAt;
        DomainValidator.validate(this);
        if (!businessDate.equals(occurredAt.atZone(BUSINESS_ZONE).toLocalDate()) || postedAt.isBefore(occurredAt)) {
            throw new IllegalArgumentException("Invalid sales posting chronology");
        }
    }

    public static PostingTime recorded(Instant occurredAt, Instant postedAt) {
        if (occurredAt == null) {
            throw new IllegalArgumentException("Missing business occurrence time");
        }
        return new PostingTime(occurredAt.atZone(BUSINESS_ZONE).toLocalDate(), occurredAt, postedAt);
    }
}
