package com.netakiryosuke.member.infrastructure.repository;

import com.netakiryosuke.member.domain.entity.IdempotencyRecord;
import com.netakiryosuke.member.domain.repository.IdempotencyRecordRepository;
import com.netakiryosuke.member.domain.valueobject.IdempotencyRecordKey;
import com.netakiryosuke.member.infrastructure.dao.IdempotencyRecordDao;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
class JdbcIdempotencyRecordRepository implements IdempotencyRecordRepository {
    private final IdempotencyRecordDao dao;
    private final DataSource dataSource;

    JdbcIdempotencyRecordRepository(IdempotencyRecordDao dao, DataSource dataSource) {
        this.dao = dao;
        this.dataSource = dataSource;
    }

    @Override
    public Optional<IdempotencyRecord> findById(IdempotencyRecordKey key) {
        return dao.selectById(key);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public IdempotencyRecord save(IdempotencyRecord record) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !TransactionSynchronizationManager.hasResource(dataSource)) {
            throw new IllegalStateException("冪等結果の記録には会員の書込みトランザクションが必要です");
        }
        dao.insert(record);
        return record;
    }
}
