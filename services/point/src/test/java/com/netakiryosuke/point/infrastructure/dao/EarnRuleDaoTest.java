package com.netakiryosuke.point.infrastructure.dao;

import com.netakiryosuke.point.domain.entity.EarnRule;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

class EarnRuleDaoTest {
    private final JdbcClient jdbcClient = Mockito.mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement = Mockito.mock(JdbcClient.StatementSpec.class, Mockito.RETURNS_SELF);
    private final JdbcClient.MappedQuerySpec<EarnRule> query = Mockito.mock();
    private final EarnRuleDao earnRuleDao = new EarnRuleDao(jdbcClient);

    @Test
    @DisplayName("版IDを指定して照会し行がなければ空を返す")
    void selectsMissingVersionById() {
        // Given
        UUID earnRuleId = UUID.randomUUID();
        stubEmptyQuery();

        // When
        Optional<EarnRule> result = earnRuleDao.selectById(earnRuleId);

        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(jdbcClient).sql(Mockito.contains("WHERE id = :earnRuleId"));
        Mockito.verify(statement).param("earnRuleId", earnRuleId);
        Mockito.verify(query).optional();
    }

    @Test
    @DisplayName("エポック直前の時刻を境界を越えずマイクロ秒精度で束縛する")
    void bindsEffectiveAtWithoutRoundingAcrossEpoch() {
        // Given
        Instant effectiveAt = Instant.parse("1969-12-31T23:59:59.999999999Z");
        stubEmptyQuery();

        // When
        Optional<EarnRule> result = earnRuleDao.selectByEffectiveAt(effectiveAt);

        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(jdbcClient).sql(Mockito.contains("effective_from <= :effectiveAt"));
        Mockito.verify(statement).param("effectiveAt", OffsetDateTime.parse("1969-12-31T23:59:59.999999Z"));
        Mockito.verify(query).optional();
    }

    @Test
    @DisplayName("採用版コードは空白・大小文字・補助文字を変更せず照合する")
    void matchesExactVersionCode() {
        // Given
        String versionCode = " V𠮷1 ";
        stubEmptyQuery();

        // When
        Optional<EarnRule> result = earnRuleDao.selectByVersionCode(versionCode);

        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(jdbcClient).sql(Mockito.contains("WHERE version_code = :versionCode"));
        Mockito.verify(statement).param("versionCode", versionCode);
        Mockito.verify(query).optional();
    }

    @Test
    @DisplayName("不正な符号点を持つ版コードはDBで別の値に変換される前に拒否する")
    void rejectsInvalidVersionCode() {
        // Given
        String nul = String.valueOf((char) 0);
        String unpairedSurrogate = String.valueOf(Character.MIN_HIGH_SURROGATE);

        // When・Then
        Assertions.assertThatThrownBy(() -> earnRuleDao.selectByVersionCode(nul))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThatThrownBy(() -> earnRuleDao.selectByVersionCode(unpairedSurrogate))
                .isInstanceOf(IllegalArgumentException.class);
        Mockito.verifyNoInteractions(jdbcClient);
    }

    private void stubEmptyQuery() {
        Mockito.when(jdbcClient.sql(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.query(Mockito.<RowMapper<EarnRule>>any())).thenReturn(query);
        Mockito.when(query.optional()).thenReturn(Optional.empty());
    }
}
