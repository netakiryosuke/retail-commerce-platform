package com.netakiryosuke.member.domain.entity;

import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import java.util.Objects;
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

    record Provisional(UUID id, UUID code, long version, Consent registrationConsent) implements Member {
        public Provisional {
            validate(id, code, version);
            Objects.requireNonNull(registrationConsent);
        }
    }

    record Full(UUID id, UUID code, long version, Consent registrationConsent, Profile profile) implements Member {
        public Full {
            validate(id, code, version);
            Objects.requireNonNull(registrationConsent);
            Objects.requireNonNull(profile);
        }

        public Full revise(Profile replacement) {
            if (!profile.birthDate().equals(replacement.birthDate())) {
                throw new IllegalArgumentException("生年月日は変更できません");
            }
            return new Full(id, code, version + 1, registrationConsent, replacement);
        }
    }

    private static void validate(UUID id, UUID code, long version) {
        Objects.requireNonNull(id);
        Objects.requireNonNull(code);
        if (id.equals(code) || version < 0) {
            throw new IllegalArgumentException("会員識別子または版が不正です");
        }
    }
}
