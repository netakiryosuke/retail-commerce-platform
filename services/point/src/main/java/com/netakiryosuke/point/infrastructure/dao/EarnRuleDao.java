package com.netakiryosuke.point.infrastructure.dao;

import com.netakiryosuke.point.domain.entity.EarnRule;
import jakarta.validation.ConstraintViolationException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class EarnRuleDao {
    private final JdbcClient jdbcClient;

    public EarnRuleDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<EarnRule> selectById(UUID earnRuleId) {
        return jdbcClient.sql("""
                SELECT
                    id,
                    version_code,
                    revision,
                    unit_yen,
                    points,
                    effective_from,
                    effective_to,
                    actor_ref,
                    reason
                FROM point.earn_rules
                WHERE id = :earnRuleId
                """)
                .param("earnRuleId", Objects.requireNonNull(earnRuleId))
                .query(this::mapRule)
                .optional();
    }

    public Optional<EarnRule> selectByVersionCode(String versionCode) {
        Objects.requireNonNull(versionCode);
        if (versionCode.codePoints().anyMatch(codePoint -> codePoint == 0
                || (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE))) {
            throw new IllegalArgumentException("Invalid earn rule version code");
        }
        return jdbcClient.sql("""
                SELECT
                    id,
                    version_code,
                    revision,
                    unit_yen,
                    points,
                    effective_from,
                    effective_to,
                    actor_ref,
                    reason
                FROM point.earn_rules
                WHERE version_code = :versionCode
                """)
                .param("versionCode", versionCode)
                .query(this::mapRule)
                .optional();
    }

    public Optional<EarnRule> selectByEffectiveAt(Instant effectiveAt) {
        OffsetDateTime databaseEffectiveAt = effectiveAt.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        return jdbcClient.sql("""
                SELECT
                    id,
                    version_code,
                    revision,
                    unit_yen,
                    points,
                    effective_from,
                    effective_to,
                    actor_ref,
                    reason
                FROM point.earn_rules
                WHERE effective_from <= :effectiveAt
                    AND (effective_to IS NULL OR effective_to > :effectiveAt)
                """)
                .param("effectiveAt", databaseEffectiveAt)
                .query(this::mapRule)
                .optional();
    }

    private EarnRule mapRule(ResultSet resultSet, int rowNumber) throws SQLException {
        try {
            OffsetDateTime effectiveTo = resultSet.getObject("effective_to", OffsetDateTime.class);
            return new EarnRule(
                    resultSet.getObject("id", UUID.class),
                    resultSet.getString("version_code"),
                    resultSet.getObject("revision", Long.class),
                    resultSet.getObject("unit_yen", Long.class),
                    resultSet.getObject("points", Long.class),
                    resultSet.getObject("effective_from", OffsetDateTime.class).toInstant(),
                    effectiveTo == null ? null : effectiveTo.toInstant(),
                    resultSet.getString("actor_ref"),
                    resultSet.getString("reason"));
        } catch (IllegalArgumentException | ConstraintViolationException | NullPointerException exception) {
            throw new IllegalStateException("Stored earn rule is invalid", exception);
        }
    }
}
