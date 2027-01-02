package com.netakiryosuke.member.domain.repository;

import com.netakiryosuke.member.domain.entity.Member;
import java.util.Optional;
import java.util.UUID;

public interface MemberRepository {
    Optional<Member> findById(UUID id);

    Optional<Member> findByIdForUpdate(UUID id);

    Member save(Member member);

    Member update(Member member);
}
