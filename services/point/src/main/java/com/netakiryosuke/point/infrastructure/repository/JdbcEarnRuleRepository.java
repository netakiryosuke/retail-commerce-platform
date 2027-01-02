package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.EarnRule;
import com.netakiryosuke.point.domain.repository.EarnRuleRepository;
import com.netakiryosuke.point.infrastructure.dao.EarnRuleDao;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcEarnRuleRepository implements EarnRuleRepository {
    private final EarnRuleDao earnRuleDao;

    public JdbcEarnRuleRepository(EarnRuleDao earnRuleDao) {
        this.earnRuleDao = earnRuleDao;
    }

    @Override
    public Optional<EarnRule> findById(UUID earnRuleId) {
        return earnRuleDao.selectById(earnRuleId);
    }

    @Override
    public Optional<EarnRule> findByVersionCode(String versionCode) {
        return earnRuleDao.selectByVersionCode(versionCode);
    }

    @Override
    public Optional<EarnRule> findByEffectiveAt(Instant effectiveAt) {
        return earnRuleDao.selectByEffectiveAt(effectiveAt);
    }
}
