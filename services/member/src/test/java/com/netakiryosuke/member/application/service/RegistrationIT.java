package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RegistrationIT {
    private final RegistrationService registrationService;
    private final MemberRepository memberRepository;
    private final MemberIdentityLinkRepository memberIdentityLinkRepository;
    private final JdbcClient jdbcClient;
    private final AuthenticatedIdentity identity = new AuthenticatedIdentity("customer", UUID.randomUUID().toString());
    private final Consent consent = new Consent("v1", Instant.EPOCH, true, false);
    private final Profile profile = new Profile("氏名", "カナ", LocalDate.of(2000, 1, 1), "000", "住所", null);

    @Autowired
    RegistrationIT(RegistrationService registrationService, MemberRepository memberRepository,
                   MemberIdentityLinkRepository memberIdentityLinkRepository, JdbcClient jdbcClient) {
        this.registrationService = registrationService;
        this.memberRepository = memberRepository;
        this.memberIdentityLinkRepository = memberIdentityLinkRepository;
        this.jdbcClient = jdbcClient;
    }

    @Test
    @DisplayName("保存結果にはDBの時刻精度と昇格前の登録同意が反映される")
    void savedConsent() {
        // Given
        Consent original = new Consent("v1", Instant.ofEpochSecond(1, 123456789));
        Member initial = registrationService.registerProvisional(identity, original);
        Member.Full promotion = new Member.Full(initial.id(), initial.code(), 1, consent, profile);
        // When
        Member saved = memberRepository.save(promotion);
        // Then
        Assertions.assertThat(saved.registrationConsent()).isEqualTo(initial.registrationConsent());
        Assertions.assertThat(memberRepository.findById(saved.id())).contains(saved);
    }

    @Test
    @DisplayName("仮登録を読み直して昇格し、競合した古い昇格では上書きしない")
    void promotion() {
        // Given
        Member initial = registrationService.registerProvisional(identity, consent);
        Member.Full stale = memberRepository.findById(initial.id()).orElseThrow().promote(0, profile);
        // When
        Member.Full full = registrationService.promote(identity, 0, profile);
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> memberRepository.save(stale));
        Assertions.assertThat(memberRepository.findById(initial.id()).orElseThrow()).isEqualTo(full);
        Assertions.assertThat(full.code()).isEqualTo(initial.code());
        Assertions.assertThat(full.version()).isEqualTo(1);
        Assertions.assertThat(memberIdentityLinkRepository.findByIssuerAndSubject(identity.issuer(), identity.subject()))
                .contains(new MemberIdentityLink(identity.issuer(), identity.subject(), initial.id()));
    }

    @Test
    @DisplayName("直接本登録後に同一主体の紐付けが失敗すると後発の会員と同意も残らない")
    void rollback() {
        // Given
        Member first = registrationService.registerFull(identity, consent, profile);
        Counts before = counts();
        // When
        Assertions.assertThatThrownBy(() -> registrationService.registerProvisional(identity, consent))
                .isInstanceOf(DuplicateKeyException.class);
        // Then
        Assertions.assertThat(counts()).isEqualTo(before);
        Assertions.assertThat(memberRepository.findById(memberIdentityLinkRepository.findByIssuerAndSubject(identity.issuer(), identity.subject()).orElseThrow().memberId()).orElseThrow()).isEqualTo(first);
        Assertions.assertThat(jdbcClient.sql("""
                SELECT COUNT(*) FROM registration_consent
                WHERE member_id = :memberId AND terms_version = 'v1' AND accepted_at = TO_TIMESTAMP(0)
                    AND newsletter AND NOT direct_mail
                """).param("memberId", first.id()).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    @DisplayName("同じ認証主体の仮登録と本登録を並行実行しても一組だけ確定する")
    void concurrentRegistration() throws Exception {
        // Given
        CyclicBarrier start = new CyclicBarrier(2);
        Counts before = counts();
        // When
        boolean provisionalWon;
        boolean fullWon;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Boolean> provisional = executor.submit(() -> attempt(start, false));
            Future<Boolean> full = executor.submit(() -> attempt(start, true));
            provisionalWon = provisional.get(20, TimeUnit.SECONDS);
            fullWon = full.get(20, TimeUnit.SECONDS);
        }
        // Then
        Assertions.assertThat(provisionalWon).isNotEqualTo(fullWon);
        Assertions.assertThat(counts()).isEqualTo(new Counts(before.members() + 1,
                before.consents() + 1, before.links() + 1));
        Assertions.assertThat(memberRepository.findById(memberIdentityLinkRepository.findByIssuerAndSubject(identity.issuer(), identity.subject()).orElseThrow().memberId()).orElseThrow()).isNotNull();
    }

    @Test
    @DisplayName("同じ主体でも発行者が異なれば別会員となり一会員への別主体の紐付けを拒否する")
    void identityUniqueness() {
        // Given
        Member first = registrationService.registerProvisional(identity, consent);
        AuthenticatedIdentity anotherIssuer = new AuthenticatedIdentity("another-issuer", identity.subject());
        // When
        Member second = registrationService.registerFull(anotherIssuer, consent, profile);
        // Then
        Assertions.assertThat(second.id()).isNotEqualTo(first.id());
        Assertions.assertThat(memberIdentityLinkRepository.findByIssuerAndSubject(identity.issuer(), identity.subject()))
                .contains(new MemberIdentityLink(identity.issuer(), identity.subject(), first.id()));
        Assertions.assertThat(memberIdentityLinkRepository.findByIssuerAndSubject(anotherIssuer.issuer(), anotherIssuer.subject()))
                .contains(new MemberIdentityLink(anotherIssuer.issuer(), anotherIssuer.subject(), second.id()));
        Assertions.assertThatThrownBy(() -> memberIdentityLinkRepository.save(
                new MemberIdentityLink(identity.issuer(), UUID.randomUUID().toString(), first.id())))
                .isInstanceOf(DuplicateKeyException.class);
    }

    private boolean attempt(CyclicBarrier start, boolean full) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        try {
            if (full) {
                registrationService.registerFull(identity, consent, profile);
            } else {
                registrationService.registerProvisional(identity, consent);
            }
            return true;
        } catch (DuplicateKeyException conflict) {
            return false;
        }
    }

    private record Counts(long members, long consents, long links) {}

    private Counts counts() {
        return jdbcClient.sql("""
                SELECT (SELECT COUNT(*) FROM members),
                       (SELECT COUNT(*) FROM registration_consent),
                       (SELECT COUNT(*) FROM identity_link)
                """).query((resultSet, rowNumber) ->
                        new Counts(resultSet.getLong(1), resultSet.getLong(2), resultSet.getLong(3))).single();
    }
}
