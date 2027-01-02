package com.netakiryosuke.point.application.service;

import com.netakiryosuke.point.domain.entity.PointTransaction;
import com.netakiryosuke.point.domain.repository.PointTransactionRepository;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import com.netakiryosuke.point.security.PointHistoryAuthentication;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PointAccountApplicationService {
    private final PointTransactionRepository pointTransactionRepository;

    public PointAccountApplicationService(PointTransactionRepository pointTransactionRepository) {
        this.pointTransactionRepository = pointTransactionRepository;
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.point.security.PointHistoryAuthentication) \
            and (hasAuthority('SCOPE_point.read') or hasAuthority('SCOPE_point.admin.read'))""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<PointTransaction> searchTransactions(UUID memberId, Instant from, Instant to,
            PointTransactionKind transactionKind, Pageable pageable) {
        UUID authorizedMemberId = currentAuthorizedMemberId();
        if (!Objects.equals(memberId, authorizedMemberId)) {
            throw new AccessDeniedException("Point history access is denied");
        }
        return pointTransactionRepository.findByMemberIdAndOccurredAtAndKind(authorizedMemberId, from, to,
                transactionKind, pageable);
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.point.security.PointHistoryAuthentication) \
            and (hasAuthority('SCOPE_point.read') or hasAuthority('SCOPE_point.admin.read'))""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PointTransaction lookupTransaction(UUID pointTransactionId) {
        UUID authorizedMemberId = currentAuthorizedMemberId();
        return pointTransactionRepository.findByMemberIdAndId(authorizedMemberId, pointTransactionId)
                .orElseThrow(PointTransactionNotFoundException::new);
    }

    private static UUID currentAuthorizedMemberId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof PointHistoryAuthentication history) || !history.isAuthenticated()) {
            throw new AccessDeniedException("Point history access is denied");
        }
        String requiredScope = history.staff() ? "SCOPE_point.admin.read" : "SCOPE_point.read";
        if (history.getAuthorities().stream().noneMatch(authority -> Objects.equals(requiredScope, authority.getAuthority()))) {
            throw new AccessDeniedException("Point history access is denied");
        }
        return history.memberId();
    }
}
