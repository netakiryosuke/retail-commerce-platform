package com.netakiryosuke.point.domain.repository;

import com.netakiryosuke.point.domain.entity.EarnRule;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface EarnRuleRepository {
    Optional<EarnRule> findById(UUID earnRuleId);

    Optional<EarnRule> findByVersionCode(String versionCode);

    Optional<EarnRule> findByEffectiveAt(Instant effectiveAt);
}
