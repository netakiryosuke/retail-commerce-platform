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
        // 復元時は世代の最初のEARN履歴から取得する。延長時の最終獲得日では代用しない。
        @NotNull
        Instant openedAt,
        @NotNull
        LocalDate lastEarnedOn,
        @NotNull
        LocalDate validThrough,
        Instant closedAt) {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Tokyo");

    public PointValidityPeriod(long epoch, Instant openedAt, LocalDate lastEarnedOn, LocalDate validThrough, Instant closedAt) {
        this.epoch = epoch;
        this.openedAt = openedAt;
        this.lastEarnedOn = lastEarnedOn;
        this.validThrough = validThrough;
        this.closedAt = closedAt;
        DomainValidator.validate(this);
        if (businessDate(openedAt).isAfter(lastEarnedOn) || !lastEarnedOn.plusYears(1).equals(validThrough)
                || (closedAt != null && !businessDate(closedAt).isAfter(validThrough))) {
            throw new IllegalArgumentException("Invalid point validity period");
        }
    }

    static LocalDate businessDate(Instant now) {
        return now.atZone(BUSINESS_ZONE).toLocalDate();
    }

    static PointValidityPeriod open(long epoch, Instant now) {
        LocalDate day = businessDate(now);
        return new PointValidityPeriod(epoch, now, day, day.plusYears(1), null);
    }

    boolean isExpiredAt(Instant now) {
        return businessDate(now).isAfter(validThrough);
    }

    PointValidityPeriod extend(Instant now) {
        LocalDate day = businessDate(now);
        if (closedAt != null || now.isBefore(openedAt) || day.isBefore(lastEarnedOn) || isExpiredAt(now)) {
            throw new IllegalStateException("Cannot extend point validity period");
        }
        return new PointValidityPeriod(epoch, openedAt, day, day.plusYears(1), null);
    }

    boolean containsReservation(Instant reservedAt) {
        return !reservedAt.isBefore(openedAt) && !isExpiredAt(reservedAt)
                && (closedAt == null || reservedAt.isBefore(closedAt));
    }

    PointValidityPeriod close(Instant now) {
        return new PointValidityPeriod(epoch, openedAt, lastEarnedOn, validThrough, now);
    }
}
