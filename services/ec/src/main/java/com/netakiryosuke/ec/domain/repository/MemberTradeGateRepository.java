package com.netakiryosuke.ec.domain.repository;

import com.netakiryosuke.ec.domain.entity.MemberTradeGate;
import java.util.Optional;
import java.util.UUID;

public interface MemberTradeGateRepository {
    Optional<MemberTradeGate> findById(UUID memberId);

    /**
     * 呼出元の書込みトランザクション内で既存の会員取引受付行をロックする。
     * 行が存在しない場合は空を返し、受付可否の判定や行の生成は行わない。
     */
    Optional<MemberTradeGate> findByIdForUpdate(UUID memberId);
}
