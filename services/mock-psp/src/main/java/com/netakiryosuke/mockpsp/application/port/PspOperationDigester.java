package com.netakiryosuke.mockpsp.application.port;

import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDigest;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;

public interface PspOperationDigester {
    OperationDigest keyHash(String merchantId, PspOperationType operation, IdempotencyKey idempotencyKey);

    OperationDigest voidInputHash(String merchantId, AuthorizationId authorizationId);

    OperationDigest captureInputHash(String merchantId, AuthorizationId authorizationId, Money captureAmount);
}
