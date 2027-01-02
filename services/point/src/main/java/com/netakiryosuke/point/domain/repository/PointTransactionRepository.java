package com.netakiryosuke.point.domain.repository;

import com.netakiryosuke.point.domain.entity.PointTransaction;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface PointTransactionRepository {
    Page<PointTransaction> findByMemberIdAndOccurredAtAndKind(UUID memberId, Instant from, Instant to,
            PointTransactionKind transactionKind, Pageable pageable);

    Optional<PointTransaction> findByMemberIdAndId(UUID memberId, UUID pointTransactionId);

    Optional<PointTransaction> findById(UUID pointTransactionId);
}
