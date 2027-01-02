package com.netakiryosuke.ec.domain.repository;

import com.netakiryosuke.ec.domain.entity.PaymentAttempt;
import java.util.Optional;
import java.util.UUID;

public interface PaymentAttemptRepository {
    PaymentAttempt save(PaymentAttempt paymentAttempt);

    Optional<PaymentAttempt> findById(UUID attemptId);

    Optional<PaymentAttempt> findByIdForUpdate(UUID attemptId);
}
