package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.support.PointPersistenceFixture;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;

@EnabledIfEnvironmentVariable(named = "POINT_JDBC_TEST_MARKER", matches = "[0-9a-f]{64}")
class EarnRuleSchemaIntegrationTest {
    private static final long MAX = 9007199254740991L;
    private static final OffsetDateTime START = OffsetDateTime.parse("2031-01-01T00:00:00Z");
    private static final OffsetDateTime NEXT = START.plusDays(1);
    private final PointPersistenceFixture fixture = new PointPersistenceFixture();

    @Test
    @DisplayName("隣接する期間と終了未定の版を保存し境界では次の版のみ有効となる")
    void storesAdjacentPeriods() {
        // Given
        String firstCode = "𠮷".repeat(64);
        String nextCode = UUID.randomUUID().toString();
        UUID firstId = UUID.randomUUID();
        UUID nextId = UUID.randomUUID();

        // When・Then
        fixture.transactionTemplate.executeWithoutResult(status -> {
            insert(firstId, firstCode, MAX, MAX, 0, START, NEXT, "𠮷".repeat(128), "𠮷".repeat(64));
            insert(nextId, nextCode, 0, 1, MAX, NEXT, null, "fixture", "fixture");
            Assertions.assertThat(fixture.jdbcClient.sql("""
                    SELECT id FROM point.earn_rules
                    WHERE effective_from <= :at AND (effective_to IS NULL OR :at < effective_to)
                    """)
                    .param("at", NEXT.minusNanos(1000))
                    .query(UUID.class)
                    .single()).isEqualTo(firstId);
            Assertions.assertThat(fixture.jdbcClient.sql("""
                    SELECT id FROM point.earn_rules
                    WHERE effective_from <= :at AND (effective_to IS NULL OR :at < effective_to)
                    """)
                    .param("at", NEXT)
                    .query(UUID.class)
                    .single()).isEqualTo(nextId);
            status.setRollbackOnly();
        });
        Assertions.assertThat(fixture.jdbcClient.sql("""
                SELECT COUNT(*) FROM point.earn_rules WHERE id IN (:firstId, :nextId)
                """)
                .param("firstId", firstId)
                .param("nextId", nextId)
                .query(Long.class)
                .single()).isZero();
    }

    @Test
    @DisplayName("期間が重なる版と終了未定の版同士をDBの排他制約で拒否する")
    void rejectsOverlappingPeriods() {
        // Given
        UUID firstId = UUID.randomUUID();
        UUID nextId = UUID.randomUUID();

        // When・Then
        reject("23P01", () -> {
            insert(firstId, key(), 0, 100, 1, START, NEXT, "fixture", "fixture");
            insert(nextId, key(), 0, 100, 1, START.plusHours(1), NEXT.plusDays(1), "fixture", "fixture");
        });
        reject("23P01", () -> {
            insert(firstId, key(), 0, 100, 1, START, null, "fixture", "fixture");
            insert(nextId, key(), 0, 100, 1, NEXT, null, "fixture", "fixture");
        });
    }

    @Test
    @DisplayName("UTCとJSTで同じ瞬間を指定した期間も重複として拒否する")
    void rejectsOverlapWithDifferentOffsets() {
        // Given
        OffsetDateTime japanStart = START.withOffsetSameInstant(ZoneOffset.ofHours(9));
        OffsetDateTime japanEnd = NEXT.withOffsetSameInstant(ZoneOffset.ofHours(9));

        // When・Then
        reject("23P01", () -> {
            insert(UUID.randomUUID(), key(), 0, 100, 1, START, NEXT, "fixture", "fixture");
            insert(UUID.randomUUID(), key(), 0, 100, 1, japanStart, japanEnd, "fixture", "fixture");
        });
    }

    @Test
    @DisplayName("採用済み版と将来版の期間重複を更新時にも拒否する")
    void rejectsOverlappingUpdate() {
        // Given
        UUID firstId = UUID.randomUUID();
        UUID nextId = UUID.randomUUID();

        // When・Then
        reject("23P01", () -> {
            insert(firstId, key(), 0, 100, 1, START, NEXT, "fixture", "fixture");
            insert(nextId, key(), 0, 100, 1, NEXT, null, "fixture", "fixture");
            fixture.jdbcClient.sql("""
                    UPDATE point.earn_rules SET effective_from = :at WHERE id = :id
                    """)
                    .param("at", NEXT.minusHours(1))
                    .param("id", nextId)
                    .update();
        });
    }

    @Test
    @DisplayName("別期間でも版コードの重複を拒否する")
    void rejectsDuplicateVersionCode() {
        // Given
        String versionCode = key();

        // When・Then
        reject("23505", () -> {
            insert(UUID.randomUUID(), versionCode, 0, 100, 1, START, NEXT, "fixture", "fixture");
            insert(UUID.randomUUID(), versionCode, 0, 100, 1, NEXT, null, "fixture", "fixture");
        });
    }

    @Test
    @DisplayName("付与単位・付与点数・改訂番号・期間・文字列境界をDBで保証する")
    void rejectsInvalidValues() {
        // Given
        UUID id = UUID.randomUUID();

        // When・Then
        reject("23514", () -> insert(id, key(), -1, 100, 1, START, NEXT, "fixture", "fixture"));
        reject("23514", () -> insert(id, key(), MAX + 1, 100, 1, START, NEXT, "fixture", "fixture"));
        reject("23514", () -> insert(id, key(), 0, 0, 1, START, NEXT, "fixture", "fixture"));
        reject("23514", () -> insert(id, key(), 0, MAX + 1, 1, START, NEXT, "fixture", "fixture"));
        reject("23514", () -> insert(id, key(), 0, 100, -1, START, NEXT, "fixture", "fixture"));
        reject("23514", () -> insert(id, key(), 0, 100, MAX + 1, START, NEXT, "fixture", "fixture"));
        reject("23514", () -> insert(id, key(), 0, 100, 1, START, START, "fixture", "fixture"));
        reject("23514", () -> insert(id, "", 0, 100, 1, START, NEXT, "fixture", "fixture"));
        reject("22001", () -> insert(id, "𠮷".repeat(65), 0, 100, 1, START, NEXT, "fixture", "fixture"));
        reject("23514", () -> insert(id, key(), 0, 100, 1, START, NEXT, "", "fixture"));
        reject("22001", () -> insert(id, key(), 0, 100, 1, START, NEXT, "𠮷".repeat(129), "fixture"));
        reject("23514", () -> insert(id, key(), 0, 100, 1, START, NEXT, "fixture", ""));
        reject("22001", () -> insert(id, key(), 0, 100, 1, START, NEXT, "fixture", "𠮷".repeat(65)));
    }

    @Test
    @DisplayName("開始・終了にPostgreSQLの無限時刻を許さず終了未定はNULLで表す")
    void rejectsInfiniteTimestamps() {
        // Given
        String finiteTime = "2031-01-01T00:00:00Z";

        // When・Then
        reject("23514", () -> insertTextPeriod("-infinity", finiteTime));
        reject("23514", () -> insertTextPeriod(finiteTime, "infinity"));
        reject("23514", () -> insertTextPeriod("infinity", null));
    }

    private void insertTextPeriod(String effectiveFrom, String effectiveTo) {
        fixture.jdbcClient.sql("""
                INSERT INTO point.earn_rules
                    (id, version_code, revision, unit_yen, points, effective_from, effective_to, actor_ref, reason)
                VALUES (:id, :versionCode, 0, 100, 1,
                        CAST(:effectiveFrom AS TIMESTAMPTZ), CAST(:effectiveTo AS TIMESTAMPTZ), 'fixture', 'fixture')
                """)
                .param("id", UUID.randomUUID())
                .param("versionCode", key())
                .param("effectiveFrom", effectiveFrom)
                .param("effectiveTo", effectiveTo, Types.VARCHAR)
                .update();
    }

    private void reject(String sqlState, Runnable action) {
        Assertions.assertThatThrownBy(() -> fixture.transactionTemplate.executeWithoutResult(status -> action.run()))
                .isInstanceOfSatisfying(DataAccessException.class, exception ->
                        Assertions.assertThat(exception.getMostSpecificCause())
                                .isInstanceOfSatisfying(SQLException.class, sqlException ->
                                        Assertions.assertThat(sqlException.getSQLState()).isEqualTo(sqlState)));
    }

    private void insert(UUID id, String versionCode, long revision, long unitYen, long points,
            OffsetDateTime effectiveFrom, OffsetDateTime effectiveTo, String actorRef, String reason) {
        fixture.jdbcClient.sql("""
                INSERT INTO point.earn_rules
                    (id, version_code, revision, unit_yen, points, effective_from, effective_to, actor_ref, reason)
                VALUES (:id, :versionCode, :revision, :unitYen, :points, :effectiveFrom, :effectiveTo, :actorRef, :reason)
                """)
                .param("id", id)
                .param("versionCode", versionCode)
                .param("revision", revision)
                .param("unitYen", unitYen)
                .param("points", points)
                .param("effectiveFrom", effectiveFrom)
                .param("effectiveTo", effectiveTo, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("actorRef", actorRef)
                .param("reason", reason)
                .update();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
