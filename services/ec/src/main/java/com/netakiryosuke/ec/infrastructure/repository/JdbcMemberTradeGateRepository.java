package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.MemberTradeGate;
import com.netakiryosuke.ec.domain.repository.MemberTradeGateRepository;
import com.netakiryosuke.ec.infrastructure.dao.MemberTradeGateDao;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class JdbcMemberTradeGateRepository implements MemberTradeGateRepository {
    private final MemberTradeGateDao memberTradeGateDao;

    public JdbcMemberTradeGateRepository(MemberTradeGateDao memberTradeGateDao) {
        this.memberTradeGateDao = memberTradeGateDao;
    }

    @Override
    public Optional<MemberTradeGate> findById(UUID memberId) {
        return memberTradeGateDao.selectById(memberId);
    }

    @Override
    public Optional<MemberTradeGate> findByIdForUpdate(UUID memberId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Member trade gate lock requires a write transaction");
        }
        return memberTradeGateDao.selectByIdForUpdate(memberId);
    }
}
