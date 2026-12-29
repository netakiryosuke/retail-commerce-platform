package com.netakiryosuke.member.domain.repository;

import com.netakiryosuke.member.domain.entity.Member;
import java.util.Optional;
import java.util.UUID;

public interface MemberRepository {
    Optional<Member> findById(UUID id);

    // 版0は新規登録。既存会員については仮会員からの昇格だけを保存する。
    Member save(Member member);
}
