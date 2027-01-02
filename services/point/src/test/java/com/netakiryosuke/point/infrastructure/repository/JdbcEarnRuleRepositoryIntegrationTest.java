package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.EarnRule;
import com.netakiryosuke.point.domain.repository.EarnRuleRepository;
import com.netakiryosuke.point.domain.shared.PointAmounts;
import com.netakiryosuke.point.infrastructure.dao.EarnRuleDao;
import com.netakiryosuke.point.support.PointPersistenceFixture;
import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "POINT_JDBC_TEST_MARKER", matches = "[0-9a-f]{64}")
class JdbcEarnRuleRepositoryIntegrationTest {
    private static final Instant START = Instant.parse("2031-01-01T00:00:00.123456Z");
    private static final Instant NEXT = START.plusSeconds(86400);
    private final PointPersistenceFixture fixture = new PointPersistenceFixture();
    private final EarnRuleRepository earnRuleRepository = new JdbcEarnRuleRepository(new EarnRuleDao(fixture.jdbcClient));

    @Test
    @DisplayName("採用済み版も有効期限に依存せずIDで全保存属性を復元する")
    void findsVersionById() {
        // Given
        EarnRule historical = new EarnRule(UUID.randomUUID(), "𠮷".repeat(64), PointAmounts.MAX, PointAmounts.MAX,
                0, START, NEXT, "𠮷".repeat(128), "𠮷".repeat(64));
        EarnRule future = new EarnRule(UUID.randomUUID(), "future", 7, 100,
                PointAmounts.MAX, NEXT, null, "actor", "reason");

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            insert(historical);
            insert(future);

            Optional<EarnRule> historicalResult = earnRuleRepository.findById(historical.id());
            Optional<EarnRule> futureResult = earnRuleRepository.findById(future.id());
            Optional<EarnRule> missingResult = earnRuleRepository.findById(UUID.randomUUID());

            Assertions.assertThat(historicalResult).contains(historical);
            Assertions.assertThat(futureResult).contains(future);
            Assertions.assertThat(missingResult).isEmpty();
            status.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("UTCとJSTの保存時刻を同じ瞬間として扱いマイクロ秒未満でも半開区間を維持する")
    void resolvesAdjacentPeriodsWithoutRoundingAcrossBoundary() {
        // Given
        EarnRule historical = new EarnRule(UUID.randomUUID(), "previous", 1, 100, 1,
                START, NEXT, "actor", "reason");
        EarnRule future = new EarnRule(UUID.randomUUID(), "next", 0, 200, 3,
                NEXT, null, "actor", "reason");

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            insert(historical);
            insert(future);

            Assertions.assertThat(earnRuleRepository.findByEffectiveAt(START.minusNanos(1))).isEmpty();
            Assertions.assertThat(earnRuleRepository.findByEffectiveAt(START)).contains(historical);
            Assertions.assertThat(earnRuleRepository.findByEffectiveAt(NEXT.minusNanos(1))).contains(historical);
            Assertions.assertThat(earnRuleRepository.findByEffectiveAt(NEXT)).contains(future);
            Assertions.assertThat(earnRuleRepository.findByEffectiveAt(NEXT.plusNanos(1))).contains(future);
            Assertions.assertThat(earnRuleRepository.findByEffectiveAt(NEXT.plusSeconds(86400))).contains(future);
            status.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("適用版のない期間を前後の版で補完しない")
    void returnsEmptyDuringGap() {
        // Given
        EarnRule historical = new EarnRule(UUID.randomUUID(), "gap-before", 0, 100, 1,
                START, NEXT, "actor", "reason");
        EarnRule future = new EarnRule(UUID.randomUUID(), "gap-after", 0, 100, 2,
                NEXT.plusSeconds(1), null, "actor", "reason");

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            insert(historical);
            insert(future);

            Assertions.assertThat(earnRuleRepository.findByEffectiveAt(NEXT)).isEmpty();
            Assertions.assertThat(earnRuleRepository.findByEffectiveAt(NEXT.plusSeconds(1).minusNanos(1))).isEmpty();
            Assertions.assertThat(earnRuleRepository.findByEffectiveAt(NEXT.plusSeconds(1))).contains(future);
            status.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("Unixエポック直前のナノ秒を境界後の版へ丸めない")
    void resolvesPreEpochBoundary() {
        // Given
        EarnRule historical = new EarnRule(UUID.randomUUID(), "epoch-before", 0, 100, 1,
                Instant.EPOCH.minusSeconds(1), Instant.EPOCH, "actor", "reason");
        EarnRule next = new EarnRule(UUID.randomUUID(), "epoch-after", 0, 100, 2,
                Instant.EPOCH, null, "actor", "reason");

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            insert(historical);
            insert(next);

            Assertions.assertThat(earnRuleRepository.findByEffectiveAt(
                    Instant.parse("1969-12-31T23:59:59.999999999Z"))).contains(historical);
            Assertions.assertThat(earnRuleRepository.findByEffectiveAt(Instant.EPOCH)).contains(next);
            status.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("出荷時に別版が有効でも採用版コードを完全一致で復元する")
    void restoresFixedVersionRatherThanCurrentlyEffectiveRule() {
        // Given
        String versionCode = " V𠮷" + "界".repeat(60) + " ";
        EarnRule historical = new EarnRule(UUID.randomUUID(), versionCode, 3, 100, 1,
                START, NEXT, "actor", "reason");
        EarnRule later = new EarnRule(UUID.randomUUID(), "next", 0, 200, 3,
                NEXT, null, "actor", "reason");

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            insert(historical);
            insert(later);

            Assertions.assertThat(earnRuleRepository.findByEffectiveAt(NEXT)).contains(later);
            Assertions.assertThat(earnRuleRepository.findByVersionCode(versionCode)).contains(historical);
            Assertions.assertThat(earnRuleRepository.findByVersionCode(versionCode.strip())).isEmpty();
            Assertions.assertThat(earnRuleRepository.findByVersionCode(versionCode.replace("V", "v"))).isEmpty();
            Assertions.assertThat(earnRuleRepository.findByVersionCode(versionCode + "界".repeat(136))).isEmpty();
            Assertions.assertThat(earnRuleRepository.findByVersionCode("unknown")).isEmpty();
            status.setRollbackOnly();
        });
    }

    private void insert(EarnRule earnRule) {
        fixture.jdbcClient.sql("""
                INSERT INTO point.earn_rules (
                    id,
                    version_code,
                    revision,
                    unit_yen,
                    points,
                    effective_from,
                    effective_to,
                    actor_ref,
                    reason
                ) VALUES (
                    :id,
                    :versionCode,
                    :revision,
                    :unitYen,
                    :points,
                    :effectiveFrom,
                    :effectiveTo,
                    :actorRef,
                    :reason
                )
                """)
                .param("id", earnRule.id())
                .param("versionCode", earnRule.versionCode())
                .param("revision", earnRule.revision())
                .param("unitYen", earnRule.unitYen())
                .param("points", earnRule.points())
                .param("effectiveFrom", earnRule.effectiveFrom().atOffset(ZoneOffset.ofHours(9)))
                .param("effectiveTo", earnRule.effectiveTo() == null ? null
                        : earnRule.effectiveTo().atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("actorRef", earnRule.actorRef())
                .param("reason", earnRule.reason())
                .update();
    }
}
