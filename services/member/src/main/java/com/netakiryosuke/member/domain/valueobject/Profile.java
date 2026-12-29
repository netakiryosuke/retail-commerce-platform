package com.netakiryosuke.member.domain.valueobject;

import java.time.LocalDate;
import java.util.Objects;

public record Profile(String name, String kana, LocalDate birthDate, String phone,
                      String address, String gender) {
    public Profile {
        Objects.requireNonNull(birthDate);
        if (name.isBlank() || kana.isBlank() || phone.isBlank() || address.isBlank()) {
            throw new IllegalArgumentException("本会員の必須項目が未入力です");
        }
        if (gender != null && gender.isBlank()) {
            gender = null;
        }
    }

    @Override
    public String toString() {
        return "Profile[redacted]";
    }
}
