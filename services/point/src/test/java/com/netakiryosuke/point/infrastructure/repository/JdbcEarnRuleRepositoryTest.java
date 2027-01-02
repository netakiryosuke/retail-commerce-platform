package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.EarnRule;
import com.netakiryosuke.point.infrastructure.dao.EarnRuleDao;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class JdbcEarnRuleRepositoryTest {
    private final EarnRuleDao earnRuleDao = Mockito.mock(EarnRuleDao.class);
    private final JdbcEarnRuleRepository earnRuleRepository = new JdbcEarnRuleRepository(earnRuleDao);

    @Test
    @DisplayName("IDで取得した版をそのまま返す")
    void returnsVersionById() {
        // Given
        EarnRule earnRule = new EarnRule(UUID.randomUUID(), "v1", 1, 100, 1,
                Instant.parse("2031-01-01T00:00:00Z"), null, "actor", "reason");
        Mockito.when(earnRuleDao.selectById(earnRule.id())).thenReturn(Optional.of(earnRule));

        // When
        Optional<EarnRule> result = earnRuleRepository.findById(earnRule.id());

        // Then
        Assertions.assertThat(result).contains(earnRule);
        Mockito.verify(earnRuleDao).selectById(earnRule.id());
        Mockito.verifyNoMoreInteractions(earnRuleDao);
    }

    @Test
    @DisplayName("採用版コードが不明なら現在有効な版へ置換しない")
    void returnsEmptyForMissingFixedVersion() {
        // Given
        String versionCode = "missing";
        Mockito.when(earnRuleDao.selectByVersionCode(versionCode)).thenReturn(Optional.empty());

        // When
        Optional<EarnRule> result = earnRuleRepository.findByVersionCode(versionCode);

        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(earnRuleDao).selectByVersionCode(versionCode);
        Mockito.verifyNoMoreInteractions(earnRuleDao);
    }

    @Test
    @DisplayName("指定時刻に適用版がなければ空を返し別時刻や別版で補完しない")
    void returnsEmptyForMissingEffectiveVersion() {
        // Given
        Instant effectiveAt = Instant.parse("2031-01-01T00:00:00.000000001Z");
        Mockito.when(earnRuleDao.selectByEffectiveAt(effectiveAt)).thenReturn(Optional.empty());

        // When
        Optional<EarnRule> result = earnRuleRepository.findByEffectiveAt(effectiveAt);

        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(earnRuleDao).selectByEffectiveAt(effectiveAt);
        Mockito.verifyNoMoreInteractions(earnRuleDao);
    }
}
