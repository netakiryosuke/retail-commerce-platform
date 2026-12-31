package com.netakiryosuke.mockpsp.domain.repository;

import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import java.util.Optional;

public interface PaymentCustomerRepository {
    Optional<PaymentCustomer> findForUpdateByMerchantIdAndId(String merchantId, PaymentCustomerId paymentCustomerId);
}
