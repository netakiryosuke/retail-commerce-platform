package com.netakiryosuke.member.application.port;

import com.netakiryosuke.member.application.port.contract.VerifiedIdentity;
import java.util.UUID;

public interface IdentityLinkRepository {
    void link(VerifiedIdentity identity, UUID memberId);

    UUID resolve(VerifiedIdentity identity);
}
