package com.netakiryosuke.point.domain.repository;

import com.netakiryosuke.point.domain.entity.PointAccount;
import java.util.Optional;
import java.util.UUID;

public interface PointAccountRepository {
    Optional<PointAccount> findById(UUID memberId);

    Optional<PointAccount> findByIdForUpdate(UUID memberId);
}
