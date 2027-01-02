package com.netakiryosuke.member.infrastructure.repository;

import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.infrastructure.dao.MemberIdentityLinkDao;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class JdbcMemberIdentityLinkRepositoryTest {
    private final MemberIdentityLinkDao memberIdentityLinkDao = Mockito.mock(MemberIdentityLinkDao.class);
    private final JdbcMemberIdentityLinkRepository memberIdentityLinkRepository =
            new JdbcMemberIdentityLinkRepository(memberIdentityLinkDao);
    private final MemberIdentityLink link = new MemberIdentityLink("issuer", "subject", UUID.randomUUID());

    @Test
    @DisplayName("発行者と主体の組から紐付け集約を復元する")
    void find() {
        // Given
        Mockito.when(memberIdentityLinkDao.selectMemberIdByIssuerAndSubject(link.issuer(), link.subject()))
                .thenReturn(Optional.of(link.memberId()));
        // When
        Optional<MemberIdentityLink> result = memberIdentityLinkRepository
                .findByIssuerAndSubject(link.issuer(), link.subject());
        // Then
        Assertions.assertThat(result).contains(link);
    }

    @Test
    @DisplayName("存在しない主体からは集約を復元しない")
    void absent() {
        // Given
        Mockito.when(memberIdentityLinkDao.selectMemberIdByIssuerAndSubject(link.issuer(), link.subject()))
                .thenReturn(Optional.empty());
        // When
        Optional<MemberIdentityLink> result = memberIdentityLinkRepository
                .findByIssuerAndSubject(link.issuer(), link.subject());
        // Then
        Assertions.assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("会員IDから唯一の認証対応を復元する")
    void findByMemberId() {
        // Given
        Mockito.when(memberIdentityLinkDao.selectByMemberId(link.memberId())).thenReturn(Optional.of(link));
        // When
        Optional<MemberIdentityLink> result = memberIdentityLinkRepository.findByMemberId(link.memberId());
        // Then
        Assertions.assertThat(result).contains(link);
    }

    @Test
    @DisplayName("会員IDに認証対応がなければ推測せず空で返す")
    void absentByMemberId() {
        // Given
        Mockito.when(memberIdentityLinkDao.selectByMemberId(link.memberId())).thenReturn(Optional.empty());
        // When
        Optional<MemberIdentityLink> result = memberIdentityLinkRepository.findByMemberId(link.memberId());
        // Then
        Assertions.assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("紐付け集約をDAOに記録する")
    void save() {
        // Given
        // When
        MemberIdentityLink result = memberIdentityLinkRepository.save(link);
        // Then
        Assertions.assertThat(result).isEqualTo(link);
        Mockito.verify(memberIdentityLinkDao).insert(link);
    }
}
