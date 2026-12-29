package com.netakiryosuke.member;

import com.netakiryosuke.member.application.port.IdentityLinks;
import com.netakiryosuke.member.application.port.contract.VerifiedIdentity;
import com.netakiryosuke.member.application.service.RegistrationService;
import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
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
    private final RegistrationService service;
    private final MemberRepository members;
    private final IdentityLinks identities;
    private final JdbcClient jdbc;
    private final VerifiedIdentity identity = new VerifiedIdentity("customer", UUID.randomUUID().toString());
    private final Consent consent = new Consent("v1", Instant.EPOCH, true, false);
    private final Profile profile = new Profile("氏名", "カナ", LocalDate.of(2000, 1, 1), "000", "住所", null);

    @Autowired
    RegistrationIT(RegistrationService service, MemberRepository members, IdentityLinks identities, JdbcClient jdbc) {
        this.service = service;
        this.members = members;
        this.identities = identities;
        this.jdbc = jdbc;
    }

    @Test
    @DisplayName("仮登録を読み直して昇格し、競合した古い昇格では上書きしない")
    void promotion() {
        // Given
        Member initial = service.registerProvisional(identity, consent);
        Member.Full stale = members.findById(initial.id()).orElseThrow().promote(0, profile);
        // When
        Member.Full full = service.promote(identity, 0, profile);
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() -> members.save(stale));
        Assertions.assertThat(members.findById(initial.id()).orElseThrow()).isEqualTo(full);
        Assertions.assertThat(full.code()).isEqualTo(initial.code());
        Assertions.assertThat(full.version()).isEqualTo(1);
    }

    @Test
    @DisplayName("直接本登録後に同一主体の紐付けが失敗すると後発の会員と同意も残らない")
    void rollback() {
        // Given
        Member first = service.registerFull(identity, consent, profile);
        Counts before = counts();
        // When
        Assertions.assertThatThrownBy(() -> service.registerProvisional(identity, consent))
                .isInstanceOf(DuplicateKeyException.class);
        // Then
        Assertions.assertThat(counts()).isEqualTo(before);
        Assertions.assertThat(members.findById(identities.resolve(identity)).orElseThrow()).isEqualTo(first);
        Assertions.assertThat(jdbc.sql("""
                SELECT count(*) FROM member.registration_consent
                WHERE member_id = ? AND terms_version = 'v1' AND accepted_at = to_timestamp(0)
                    AND newsletter AND NOT direct_mail
                """).param(first.id()).query(Integer.class).single()).isEqualTo(1);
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
        Assertions.assertThat(members.findById(identities.resolve(identity)).orElseThrow()).isNotNull();
    }

    private boolean attempt(CyclicBarrier start, boolean full) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        try {
            if (full) {
                service.registerFull(identity, consent, profile);
            } else {
                service.registerProvisional(identity, consent);
            }
            return true;
        } catch (DuplicateKeyException conflict) {
            return false;
        }
    }

    private record Counts(long members, long consents, long links) {}

    private Counts counts() {
        return jdbc.sql("""
                SELECT (SELECT count(*) FROM member.members),
                       (SELECT count(*) FROM member.registration_consent),
                       (SELECT count(*) FROM member.identity_link)
                """).query((rs, row) -> new Counts(rs.getLong(1), rs.getLong(2), rs.getLong(3))).single();
    }
}
