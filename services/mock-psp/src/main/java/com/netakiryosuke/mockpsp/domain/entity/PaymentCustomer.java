package com.netakiryosuke.mockpsp.domain.entity;

import com.netakiryosuke.mockpsp.domain.validation.DomainValidator;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantId;
import com.netakiryosuke.mockpsp.domain.valueobject.MockInstrumentCode;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public record PaymentCustomer(
    @NotNull
    @Valid
    PaymentCustomerId id,
    @NotNull
    @Valid
    MerchantId merchantId,
    @NotNull
    @Valid
    MerchantCustomerReference merchantCustomerReference,
    @NotNull
    List<@NotNull @Valid PaymentMethod> methods
) {
    public PaymentCustomer(PaymentCustomerId id, MerchantId merchantId,
            MerchantCustomerReference merchantCustomerReference, List<PaymentMethod> methods) {
        this.id = id;
        this.merchantId = merchantId;
        this.merchantCustomerReference = merchantCustomerReference;
        this.methods = methods == null ? null : Collections.unmodifiableList(new ArrayList<>(methods));
        DomainValidator.validate(this);
        Set<PaymentMethodId> methodIds = new HashSet<>();
        for (PaymentMethod method : this.methods) {
            if (!id.equals(method.customerId()) || !methodIds.add(method.id())) {
                throw new IllegalArgumentException("Invalid payment method membership");
            }
        }
    }

    public static PaymentCustomer register(PaymentCustomerId id, MerchantId merchantId,
            MerchantCustomerReference merchantCustomerReference) {
        if (id == null || id.value().version() != 7 || id.value().variant() != 2) {
            throw new IllegalArgumentException("New payment customer identifier must be UUIDv7");
        }
        return new PaymentCustomer(id, merchantId, merchantCustomerReference, List.of());
    }

    public PaymentCustomer registerMethod(PaymentMethodId paymentMethodId, MockInstrumentCode instrumentCode,
            Instant now) {
        List<PaymentMethod> updated = new ArrayList<>(methods);
        updated.add(PaymentMethod.register(paymentMethodId, id, instrumentCode, now));
        return new PaymentCustomer(id, merchantId, merchantCustomerReference, updated);
    }

    public PaymentMethod lookupMethod(PaymentMethodId paymentMethodId) {
        return methods.stream().filter(method -> method.id().equals(paymentMethodId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Payment method not found"));
    }

    public PaymentMethod requireActiveMethod(MerchantId expectedMerchantId, PaymentMethodId paymentMethodId) {
        if (!merchantId.equals(expectedMerchantId)) {
            throw new IllegalArgumentException("Payment method not found");
        }
        PaymentMethod method = lookupMethod(paymentMethodId);
        if (method.state() != PaymentMethodState.ACTIVE) {
            throw new IllegalStateException("Payment method is inactive");
        }
        return method;
    }

    public PaymentCustomer deactivateMethod(PaymentMethodId paymentMethodId) {
        PaymentMethod method = lookupMethod(paymentMethodId);
        if (method.state() == PaymentMethodState.INACTIVE) {
            return this;
        }
        List<PaymentMethod> updated = methods.stream()
                .map(current -> current.id().equals(paymentMethodId) ? method.deactivate() : current).toList();
        return new PaymentCustomer(id, merchantId, merchantCustomerReference, updated);
    }
}
