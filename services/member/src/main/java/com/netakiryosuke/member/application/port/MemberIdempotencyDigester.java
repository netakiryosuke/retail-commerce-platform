package com.netakiryosuke.member.application.port;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.IdempotencyRecordKey;
import com.netakiryosuke.member.domain.valueobject.IdempotencyRecordKey.Operation;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.security.AuthenticatedIdentity;

/** 検証済み認証主体と業務値から冪等記録キーおよび要求照合値を生成する。 */
public interface MemberIdempotencyDigester {
    IdempotencyRecordKey recordKey(AuthenticatedIdentity actor, Operation operation, String rawIdempotencyKey);

    String register(AuthenticatedIdentity actor, Consent consent);

    String register(AuthenticatedIdentity actor, Consent consent, Profile profile);

    String promote(AuthenticatedIdentity actor, Member.Full member, long expectedVersion);

    String update(AuthenticatedIdentity actor, Member member, long expectedVersion);
}
