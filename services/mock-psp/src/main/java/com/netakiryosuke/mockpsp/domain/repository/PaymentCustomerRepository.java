package com.netakiryosuke.mockpsp.domain.repository;

import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import java.util.Optional;

public interface PaymentCustomerRepository {
    Optional<PaymentCustomer> findByMerchantIdAndId(String merchantId, PaymentCustomerId paymentCustomerId);

    Optional<PaymentCustomer> findByMerchantIdAndMerchantCustomerReference(String merchantId,
            MerchantCustomerReference merchantCustomerReference);

    Optional<PaymentCustomer> findForUpdateByMerchantIdAndId(String merchantId, PaymentCustomerId paymentCustomerId);

    PaymentCustomer save(PaymentCustomer customer);
}
