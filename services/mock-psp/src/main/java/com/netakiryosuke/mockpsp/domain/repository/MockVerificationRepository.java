package com.netakiryosuke.mockpsp.domain.repository;

import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import java.util.Optional;

public interface MockVerificationRepository {
    Optional<MockVerification> findByMerchantIdAndId(String merchantId, VerificationId verificationId);

    Optional<MockVerification> findForUpdateByIdAndPaymentMethodId(VerificationId verificationId, PaymentMethodId paymentMethodId);

    MockVerification save(MockVerification verification);
}
