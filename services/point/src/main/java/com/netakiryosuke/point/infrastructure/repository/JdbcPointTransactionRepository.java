package com.netakiryosuke.point.infrastructure.repository;

import com.netakiryosuke.point.domain.entity.PointTransaction;
import com.netakiryosuke.point.domain.repository.PointTransactionRepository;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import com.netakiryosuke.point.infrastructure.dao.PointTransactionDao;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPointTransactionRepository implements PointTransactionRepository {
    private final PointTransactionDao pointTransactionDao;

    public JdbcPointTransactionRepository(PointTransactionDao pointTransactionDao) {
        this.pointTransactionDao = pointTransactionDao;
    }

    @Override
    public Page<PointTransaction> findByMemberIdAndOccurredAtAndKind(UUID memberId, Instant from, Instant to,
            PointTransactionKind transactionKind, Pageable pageable) {
        if (memberId == null || (from != null && to != null && from.isAfter(to))
                || pageable == null || pageable.isUnpaged() || pageable.getSort().isSorted()
                || pageable.getPageNumber() < 0 || pageable.getPageSize() < 1 || pageable.getPageSize() > 100) {
            throw new IllegalArgumentException("Invalid point transaction search criteria");
        }
        PointTransactionDao.PointTransactionPage page = pointTransactionDao.selectByMemberIdAndOccurredAtAndKind(
                memberId, timestampBoundary(from), timestampBoundary(to), transactionKind == null ? null : transactionKind.name(),
                pageable.getOffset(), pageable.getPageSize());
        return new PageImpl<>(page.rows().stream().map(JdbcPointTransactionRepository::map).toList(),
                pageable, page.totalElements());
    }

    @Override
    public Optional<PointTransaction> findByMemberIdAndId(UUID memberId, UUID pointTransactionId) {
        return pointTransactionDao.selectByMemberIdAndId(memberId, pointTransactionId)
                .map(JdbcPointTransactionRepository::map);
    }

    @Override
    public Optional<PointTransaction> findById(UUID pointTransactionId) {
        return pointTransactionDao.selectById(pointTransactionId).map(JdbcPointTransactionRepository::map);
    }

    private static OffsetDateTime timestampBoundary(Instant instant) {
        if (instant == null) {
            return null;
        }
        int remainder = instant.getNano() % 1000;
        Instant boundary = remainder == 0 ? instant : instant.plusNanos(1000 - remainder);
        return OffsetDateTime.ofInstant(boundary, ZoneOffset.UTC);
    }

    private static PointTransaction map(PointTransactionDao.PointTransactionRow row) {
        try {
            return new PointTransaction(row.id(), row.memberId(), PointTransactionKind.valueOf(row.kind()),
                    row.balanceDelta(), row.reservedDelta(), row.availablePrincipalDelta(),
                    row.realizedDebtDelta(), row.resultingBalance(), row.resultingReserved(),
                    row.epoch(), row.occurredAt().toInstant(), row.operationRef(), row.sequence(),
                    row.actorRef(), row.reasonCode());
        } catch (IllegalArgumentException | ConstraintViolationException exception) {
            throw new IllegalStateException("Stored point transaction is invalid", exception);
        }
    }
}
