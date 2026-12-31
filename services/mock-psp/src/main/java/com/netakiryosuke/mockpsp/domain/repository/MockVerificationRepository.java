package com.netakiryosuke.mockpsp.domain.repository;

import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import java.time.Instant;
import java.util.Optional;

public interface MockVerificationRepository {
    Optional<MockVerification> findForUpdate(VerificationId verificationId, PaymentMethodId paymentMethodId);

    void consume(MockVerification verification, Instant acceptedAt);
}
