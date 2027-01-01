package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.validation.CodePointLength;
import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record PaymentCustomer(
    @NotNull
    @Valid
    PaymentCustomerId id,
    @NotBlank
    @CodePointLength(max = 128)
    String merchantId,
    @NotNull
    @Valid
    MerchantCustomerReference merchantCustomerReference,
    @NotNull
    List<@NotNull @Valid PaymentMethod> paymentMethods
) {
    public PaymentCustomer(PaymentCustomerId id, String merchantId,
            MerchantCustomerReference merchantCustomerReference, List<PaymentMethod> paymentMethods) {
        this.id = id;
        this.merchantId = merchantId;
        this.merchantCustomerReference = merchantCustomerReference;
        this.paymentMethods = paymentMethods == null ? null : Collections.unmodifiableList(new ArrayList<>(paymentMethods));
        DomainValidator.validate(this);
        Set<PaymentMethodId> paymentMethodIds = new HashSet<>();
        for (PaymentMethod paymentMethod : this.paymentMethods) {
            if (!id.equals(paymentMethod.paymentCustomerId()) || !paymentMethodIds.add(paymentMethod.id())) {
                throw new IllegalArgumentException("Invalid payment method membership");
            }
        }
    }

    public static PaymentCustomer register(PaymentCustomerId id, String merchantId,
            MerchantCustomerReference merchantCustomerReference) {
        if (id == null || id.value().version() != 7 || id.value().variant() != 2) {
            throw new IllegalArgumentException("New payment customer identifier must be UUIDv7");
        }
        return new PaymentCustomer(id, merchantId, merchantCustomerReference, List.of());
    }

    public PaymentCustomer registerPaymentMethod(PaymentMethodId paymentMethodId, MockInstrumentCode mockInstrumentCode,
            Instant now) {
        List<PaymentMethod> updated = new ArrayList<>(paymentMethods);
        updated.add(PaymentMethod.register(paymentMethodId, id, mockInstrumentCode, now));
        return new PaymentCustomer(id, merchantId, merchantCustomerReference, updated);
    }

    public PaymentMethod lookupPaymentMethod(PaymentMethodId paymentMethodId) {
        return findPaymentMethod(paymentMethodId).orElseThrow(() -> new IllegalArgumentException("Payment method not found"));
    }

    public Optional<PaymentMethod> findPaymentMethod(PaymentMethodId paymentMethodId) {
        return paymentMethods.stream().filter(paymentMethod -> paymentMethod.id().equals(paymentMethodId)).findFirst();
    }

    public PaymentMethod requireActivePaymentMethod(String expectedMerchantId, PaymentMethodId paymentMethodId) {
        if (!Objects.equals(merchantId, expectedMerchantId)) {
            throw new IllegalArgumentException("Payment method not found");
        }
        PaymentMethod paymentMethod = lookupPaymentMethod(paymentMethodId);
        if (paymentMethod.state() != PaymentMethodState.ACTIVE) {
            throw new IllegalStateException("Payment method is inactive");
        }
        return paymentMethod;
    }

    public PaymentCustomer deactivatePaymentMethod(PaymentMethodId paymentMethodId) {
        PaymentMethod paymentMethod = lookupPaymentMethod(paymentMethodId);
        if (paymentMethod.state() == PaymentMethodState.INACTIVE) {
            return this;
        }
        List<PaymentMethod> updated = paymentMethods.stream()
                .map(current -> current.id().equals(paymentMethodId) ? paymentMethod.deactivate() : current).toList();
        return new PaymentCustomer(id, merchantId, merchantCustomerReference, updated);
    }
}
