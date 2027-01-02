package com.netakiryosuke.ec.domain.repository;

import com.netakiryosuke.ec.domain.entity.MemberTradeGate;
import java.util.Optional;
import java.util.UUID;

public interface MemberTradeGateRepository {
    Optional<MemberTradeGate> findById(UUID memberId);

    Optional<MemberTradeGate> findByIdForUpdate(UUID memberId);
}
