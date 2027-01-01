package com.netakiryosuke.member.domain.repository;

import com.netakiryosuke.member.domain.entity.IdempotencyRecord;
import com.netakiryosuke.member.domain.valueobject.IdempotencyRecordKey;
import java.util.Optional;

public interface IdempotencyRecordRepository {
    Optional<IdempotencyRecord> findById(IdempotencyRecordKey key);

    IdempotencyRecord save(IdempotencyRecord record);
}
