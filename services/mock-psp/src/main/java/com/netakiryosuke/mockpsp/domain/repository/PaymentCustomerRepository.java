package com.netakiryosuke.mockpsp.domain.repository;

import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import java.util.Optional;

public interface PaymentCustomerRepository {
    Optional<PaymentCustomer> findActiveForUpdate(String merchantId, PaymentMethodId paymentMethodId);
}
