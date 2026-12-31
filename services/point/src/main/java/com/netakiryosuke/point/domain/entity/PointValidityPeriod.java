package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.validation.DomainValidator;
import com.netakiryosuke.point.domain.valueobject.PointAmounts;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

public record PointValidityPeriod(
        @Positive
        @Max(PointAmounts.MAX)
        long epoch,
        @NotNull
        LocalDate lastEarnedOn,
        @NotNull
        LocalDate validThrough,
        Instant closedAt) {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Tokyo");

    public PointValidityPeriod(long epoch, LocalDate lastEarnedOn, LocalDate validThrough, Instant closedAt) {
        this.epoch = epoch;
        this.lastEarnedOn = lastEarnedOn;
        this.validThrough = validThrough;
        this.closedAt = closedAt;
        DomainValidator.validate(this);
        if (!lastEarnedOn.plusYears(1).equals(validThrough)
                || (closedAt != null && !businessDate(closedAt).isAfter(validThrough))) {
            throw new IllegalArgumentException("Invalid point validity period");
        }
    }

    static LocalDate businessDate(Instant now) {
        return now.atZone(BUSINESS_ZONE).toLocalDate();
    }

    static PointValidityPeriod open(long epoch, Instant now) {
        LocalDate day = businessDate(now);
        return new PointValidityPeriod(epoch, day, day.plusYears(1), null);
    }

    boolean isExpiredAt(Instant now) {
        return businessDate(now).isAfter(validThrough);
    }

    PointValidityPeriod extend(Instant now) {
        LocalDate day = businessDate(now);
        if (closedAt != null || day.isBefore(lastEarnedOn) || isExpiredAt(now)) {
            throw new IllegalStateException("Cannot extend point validity period");
        }
        return open(epoch, now);
    }

    PointValidityPeriod close(Instant now) {
        return new PointValidityPeriod(epoch, lastEarnedOn, validThrough, now);
    }
}
