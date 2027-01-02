package com.netakiryosuke.member.domain.repository;

import java.util.UUID;

public interface MemberWithdrawalStateRepository {
    boolean hasPendingWithdrawal(UUID memberId);
}
