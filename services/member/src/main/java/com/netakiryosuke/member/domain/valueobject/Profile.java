package com.netakiryosuke.member.domain.valueobject;

import com.netakiryosuke.member.domain.validation.CodePointLength;
import com.netakiryosuke.member.domain.validation.DomainValidator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

public record Profile(@NotBlank @CodePointLength(max = 100) String name,
                      @NotBlank @CodePointLength(max = 100) String kana,
                      @NotNull LocalDate birthDate,
                      @NotBlank @CodePointLength(max = 32) String phone,
                      @NotBlank @CodePointLength(max = 500) String address,
                      @CodePointLength(max = 32) String gender) {
    public Profile(String name, String kana, LocalDate birthDate, String phone, String address, String gender) {
        this.name = name;
        this.kana = kana;
        this.birthDate = birthDate;
        this.phone = phone;
        this.address = address;
        this.gender = gender != null && gender.isBlank() ? null : gender;
        DomainValidator.validate(this);
    }

    @Override
    public String toString() {
        return "Profile[redacted]";
    }
}
