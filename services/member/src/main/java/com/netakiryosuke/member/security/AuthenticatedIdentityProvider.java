package com.netakiryosuke.member.security;

public interface AuthenticatedIdentityProvider {
    VerifiedCustomer current();

    record VerifiedCustomer(
        AuthenticatedIdentity identity,
        String verifiedEmail
    ) {
        @Override
        public String toString() {
            return "VerifiedCustomer[redacted]";
        }
    }
}
