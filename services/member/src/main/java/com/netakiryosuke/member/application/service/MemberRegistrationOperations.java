package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.IdempotencyKey;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import java.util.function.Supplier;

public interface MemberRegistrationOperations {
    Member.Provisional register(AuthenticatedIdentity identity, IdempotencyKey idempotencyKey,
            Consent consent, Supplier<Member.Provisional> create);

    Member.Full register(AuthenticatedIdentity identity, IdempotencyKey idempotencyKey,
            Consent consent, Profile profile, Supplier<Member.Full> create);

    Member.Full promote(AuthenticatedIdentity identity, IdempotencyKey idempotencyKey,
            Member.Full member, long expectedVersion, Supplier<Member.Full> change);
}
