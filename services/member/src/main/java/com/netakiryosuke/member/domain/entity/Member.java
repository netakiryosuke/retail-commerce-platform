package com.netakiryosuke.member.domain.entity;

import com.netakiryosuke.member.domain.validation.DomainValidator;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public sealed interface Member {
    UUID id();
    UUID code();
    long version();
    Consent registrationConsent();

    default Full promote(long expectedVersion, Profile profile) {
        if (version() != expectedVersion || !(this instanceof Provisional)) {
            throw new IllegalStateException("現在の会員状態と版では昇格できません");
        }
        return new Full(id(), code(), version() + 1, registrationConsent(), profile);
    }

    record Provisional(
        @NotNull
        UUID id,
        @NotNull
        UUID code,
        @PositiveOrZero
        long version,
        @NotNull
        @Valid
        Consent registrationConsent
    ) implements Member {
        public Provisional(UUID id, UUID code, long version, Consent registrationConsent) {
            this.id = id;
            this.code = code;
            this.version = version;
            this.registrationConsent = registrationConsent;
            DomainValidator.validate(this);
            validateIdentifiers(id, code);
        }
    }

    record Full(
        @NotNull
        UUID id,
        @NotNull
        UUID code,
        @PositiveOrZero
        long version,
        @NotNull
        @Valid
        Consent registrationConsent,
        @NotNull
        @Valid
        Profile profile
    ) implements Member {
        public Full(UUID id, UUID code, long version, Consent registrationConsent, Profile profile) {
            this.id = id;
            this.code = code;
            this.version = version;
            this.registrationConsent = registrationConsent;
            this.profile = profile;
            DomainValidator.validate(this);
            validateIdentifiers(id, code);
        }

        public Full revise(Profile replacement) {
            if (replacement == null || !profile.birthDate().equals(replacement.birthDate())) {
                throw new IllegalArgumentException("生年月日は変更できません");
            }
            return new Full(id, code, version + 1, registrationConsent, replacement);
        }
    }

    private static void validateIdentifiers(UUID id, UUID code) {
        if (id.equals(code)) {
            throw new IllegalArgumentException("会員識別子が不正です");
        }
    }
}
