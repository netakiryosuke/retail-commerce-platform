package com.netakiryosuke.ec.domain.valueobject;

import com.netakiryosuke.ec.domain.validation.CodePointLength;
import com.netakiryosuke.ec.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotNull;

public record DeliveryDestination(
        @NotNull @CodePointLength(min = 1, max = 100) String recipientName,
        @NotNull @CodePointLength(min = 1, max = 10) String postalCode,
        @NotNull @CodePointLength(min = 1, max = 20) String prefecture,
        @NotNull @CodePointLength(min = 1, max = 100) String city,
        @NotNull @CodePointLength(min = 1, max = 150) String addressLine1,
        @CodePointLength(min = 1, max = 100) String addressLine2,
        @NotNull @CodePointLength(min = 1, max = 32) String phone
) {
    public DeliveryDestination(String recipientName, String postalCode, String prefecture, String city,
            String addressLine1, String addressLine2, String phone) {
        this.recipientName = recipientName;
        this.postalCode = postalCode;
        this.prefecture = prefecture;
        this.city = city;
        this.addressLine1 = addressLine1;
        this.addressLine2 = addressLine2;
        this.phone = phone;
        DomainValidator.validate(this);
    }

    @Override
    public String toString() {
        return "DeliveryDestination[redacted]";
    }
}
