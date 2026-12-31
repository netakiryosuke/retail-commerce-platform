package com.netakiryosuke.point.domain.entity;

import com.netakiryosuke.point.domain.shared.PointAmounts;
import com.netakiryosuke.point.domain.validation.CodePointLength;
import com.netakiryosuke.point.domain.validation.DomainValidator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record EarnRule(
        @NotNull
        UUID id,
        @NotNull
        @CodePointLength(max = 64)
        String versionCode,
        @PositiveOrZero
        @Max(PointAmounts.MAX)
        long revision,
        @Positive
        @Max(PointAmounts.MAX)
        long unitYen,
        @PositiveOrZero
        @Max(PointAmounts.MAX)
        long points,
        @NotNull
        Instant effectiveFrom,
        Instant effectiveTo,
        @NotNull
        @CodePointLength(max = 128)
        String actorRef,
        @NotNull
        @CodePointLength(max = 64)
        String reason) {

    public EarnRule(UUID id, String versionCode, long revision, long unitYen, long points,
            Instant effectiveFrom, Instant effectiveTo, String actorRef, String reason) {
        this.id = id;
        this.versionCode = versionCode;
        this.revision = revision;
        this.unitYen = unitYen;
        this.points = points;
        this.effectiveFrom = effectiveFrom;
        this.effectiveTo = effectiveTo;
        this.actorRef = actorRef;
        this.reason = reason;
        DomainValidator.validate(this);
        if (effectiveTo != null && !effectiveFrom.isBefore(effectiveTo)) {
            throw new IllegalArgumentException("Invalid earn rule effective period");
        }
    }

    public boolean isEffectiveAt(Instant effectiveAt) {
        return !effectiveAt.isBefore(effectiveFrom)
                && (effectiveTo == null || effectiveAt.isBefore(effectiveTo));
    }

    public boolean overlaps(EarnRule other) {
        return (effectiveTo == null || other.effectiveFrom.isBefore(effectiveTo))
                && (other.effectiveTo == null || effectiveFrom.isBefore(other.effectiveTo));
    }

    public EarnRule updateFuture(long expectedRevision, long unitYen, long points,
            Instant effectiveFrom, Instant effectiveTo, String actorRef, String reason, Instant now) {
        if (revision != expectedRevision) {
            throw new IllegalStateException("Earn rule revision mismatch");
        }
        if (!this.effectiveFrom.isAfter(now) || !Objects.requireNonNull(effectiveFrom).isAfter(now)) {
            throw new IllegalStateException("Earn rule is not a future version");
        }
        return new EarnRule(id, versionCode, Math.incrementExact(revision), unitYen, points,
                effectiveFrom, effectiveTo, actorRef, reason);
    }

    public EarnRule closeAt(Instant effectiveTo, Instant now) {
        if (this.effectiveTo != null || Objects.requireNonNull(effectiveTo).isBefore(now)) {
            throw new IllegalStateException("Cannot close earn rule period");
        }
        return new EarnRule(id, versionCode, Math.incrementExact(revision), unitYen, points,
                effectiveFrom, effectiveTo, actorRef, reason);
    }
}
