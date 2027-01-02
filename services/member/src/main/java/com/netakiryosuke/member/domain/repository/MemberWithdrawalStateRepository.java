package com.netakiryosuke.member.domain.repository;

import com.netakiryosuke.member.domain.valueobject.WithdrawalRequestStatus;
import java.util.Set;
import java.util.UUID;

public interface MemberWithdrawalStateRepository {
    boolean existsByMemberIdAndStatusIn(UUID memberId, Set<WithdrawalRequestStatus> statuses);
}
