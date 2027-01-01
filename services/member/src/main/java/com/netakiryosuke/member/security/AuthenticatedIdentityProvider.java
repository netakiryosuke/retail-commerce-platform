package com.netakiryosuke.member.security;

import com.netakiryosuke.member.domain.valueobject.VerifiedEmail;
import java.util.Objects;

public interface AuthenticatedIdentityProvider {
    VerifiedCustomer current();

    record VerifiedCustomer(
        AuthenticatedIdentity identity,
        VerifiedEmail verifiedEmail
    ) {
        public VerifiedCustomer {
            Objects.requireNonNull(identity);
            Objects.requireNonNull(verifiedEmail);
        }

        @Override
        public String toString() {
            return "VerifiedCustomer[redacted]";
        }
    }
}
