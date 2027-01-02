package com.netakiryosuke.mockpsp.application.port;

import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantRefundReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockVerificationToken;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;

public interface PspOperationDigester {
    OperationDigest keyHash(String merchantId, PspOperationType operation, IdempotencyKey idempotencyKey);

    OperationDigest authorizeInputHash(String merchantId, PaymentCustomerId paymentCustomerId,
            PaymentMethodId paymentMethodId, MerchantAttemptId merchantAttemptId, Money authorizationAmount,
            MockVerificationToken mockVerificationToken);

    OperationDigest voidInputHash(String merchantId, AuthorizationId authorizationId);

    OperationDigest captureInputHash(String merchantId, AuthorizationId authorizationId, Money captureAmount);

    OperationDigest refundInputHash(String merchantId, CaptureId captureId,
            MerchantRefundReference merchantRefundReference, Money refundAmount);
}
