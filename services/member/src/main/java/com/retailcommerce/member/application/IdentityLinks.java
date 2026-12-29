package com.retailcommerce.member.application;

import java.util.UUID;

public interface IdentityLinks {
    void link(VerifiedIdentity identity, UUID memberId);

    UUID resolve(VerifiedIdentity identity);
}
