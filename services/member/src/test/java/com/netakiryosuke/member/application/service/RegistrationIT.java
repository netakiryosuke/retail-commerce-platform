package com.netakiryosuke.member.application.service;

import com.netakiryosuke.member.domain.entity.Member;
import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.domain.valueobject.Consent;
import com.netakiryosuke.member.domain.valueobject.Profile;
import com.netakiryosuke.member.security.AuthenticatedIdentity;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RegistrationIT {
    private final RegistrationService registrationService;
    private final MemberRepository memberRepository;
    private final MemberIdentityLinkRepository memberIdentityLinkRepository;
    private final JdbcClient jdbcClient;
    private final DataSource dataSource;
    private final TransactionTemplate transaction;
    private Connection migrationConnection;
    private final AuthenticatedIdentity identity = new AuthenticatedIdentity("customer", UUID.randomUUID().toString());
    private final Consent consent = new Consent("v1", Instant.EPOCH, true, false);
    private final Profile profile = new Profile("氏名", "カナ", LocalDate.of(2000, 1, 1), "000", "住所", null);

    @Autowired
    RegistrationIT(RegistrationService registrationService, MemberRepository memberRepository,
                   MemberIdentityLinkRepository memberIdentityLinkRepository, JdbcClient jdbcClient, DataSource dataSource,
                   PlatformTransactionManager transactionManager) {
        this.registrationService = registrationService;
        this.memberRepository = memberRepository;
        this.memberIdentityLinkRepository = memberIdentityLinkRepository;
        this.jdbcClient = jdbcClient;
        this.dataSource = dataSource;
        this.transaction = new TransactionTemplate(transactionManager);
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
    @DisplayName("本会員のプロフィールと販促同意を同一トランザクションで更新して履歴を保存する")
    void reviseFullMember() {
        // Given
        Member initial = registrationService.registerFull(identity, consent, profile);
        Consent replacementConsent = new Consent("v1", initial.registrationConsent().acceptedAt(), false, true);
        Profile replacementProfile = new Profile("変更後", profile.kana(), profile.birthDate(), profile.phone(),
                "新住所", "回答");
        Member candidate = new Member.Full(initial.id(), initial.code(), initial.version(), replacementConsent,
                replacementProfile);
        // When
        Member updated = transaction.execute(status -> memberRepository.save(initial.revise(candidate, 0)));
        // Then
        Assertions.assertThat(updated).isEqualTo(new Member.Full(initial.id(), initial.code(), 1,
                replacementConsent, replacementProfile));
        Assertions.assertThat(memberRepository.findById(initial.id())).contains(updated);
        Assertions.assertThat(marketingHistory(initial.id())).containsExactly("DIRECT_MAIL:true:1", "NEWSLETTER:false:1");
        Assertions.assertThat(jdbcClient.sql("SELECT id FROM marketing_consent_histories WHERE member_id = :id")
                .param("id", initial.id()).query(UUID.class).list()).hasSize(2)
                .allSatisfy(historyId -> Assertions.assertThat(historyId.version()).isEqualTo(7));
        Assertions.assertThat(jdbcClient.sql("SELECT COUNT(DISTINCT changed_at) FROM marketing_consent_histories WHERE member_id = :id")
                .param("id", initial.id()).query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    @DisplayName("仮会員は同意だけを更新でき変更のないチャネルには履歴を追加しない")
    void reviseProvisionalMember() {
        // Given
        Member initial = registrationService.registerProvisional(identity, consent);
        Consent replacementConsent = new Consent("v1", initial.registrationConsent().acceptedAt(), false, false);
        Member candidate = new Member.Provisional(initial.id(), initial.code(), initial.version(), replacementConsent);
        // When
        Member updated = transaction.execute(status -> memberRepository.save(initial.revise(candidate, 0)));
        Member updatedAgain = transaction.execute(status -> memberRepository.save(updated.revise(updated, 1)));
        // Then
        Assertions.assertThat(updatedAgain).isEqualTo(new Member.Provisional(initial.id(), initial.code(), 2,
                replacementConsent));
        Assertions.assertThat(marketingHistory(initial.id())).containsExactly("NEWSLETTER:false:1");
    }

    @Test
    @DisplayName("更新トランザクションがロールバックされれば会員・同意・履歴を残さない")
    void rollbackRevision() {
        // Given
        Member initial = registrationService.registerProvisional(identity, consent);
        Consent replacement = new Consent("v1", initial.registrationConsent().acceptedAt(), false, true);
        Member candidate = new Member.Provisional(initial.id(), initial.code(), 0, replacement);
        // When
        transaction.executeWithoutResult(status -> {
            memberRepository.save(initial.revise(candidate, 0));
            status.setRollbackOnly();
        });
        // Then
        Assertions.assertThat(memberRepository.findById(initial.id())).contains(initial);
        Assertions.assertThat(marketingHistory(initial.id())).isEmpty();
    }

    @Test
    @DisplayName("更新済みの版や改変された生年月日では上書きできない")
    void rejectInvalidRevision() {
        // Given
        Member initial = registrationService.registerFull(identity, consent, profile);
        Member revision = initial.revise(initial, 0);
        Member updated = transaction.execute(status -> memberRepository.save(revision));
        Profile altered = new Profile(profile.name(), profile.kana(), profile.birthDate().plusDays(1),
                profile.phone(), profile.address(), profile.gender());
        Member.Full forged = new Member.Full(initial.id(), initial.code(), 2, initial.registrationConsent(), altered);
        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                transaction.execute(status -> memberRepository.save(revision)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                transaction.execute(status -> memberRepository.save(forged)));
        Assertions.assertThat(memberRepository.findById(initial.id())).contains(updated);
        Assertions.assertThat(marketingHistory(initial.id())).isEmpty();
    }

    @Test
    @DisplayName("同じ版から並行して同意を変更した場合は一件だけ確定する")
    void concurrentRevision() throws Exception {
        // Given
        Member initial = registrationService.registerProvisional(identity, consent);
        Consent replacement = new Consent("v1", initial.registrationConsent().acceptedAt(), false, true);
        Member candidate = new Member.Provisional(initial.id(), initial.code(), 0, replacement);
        Member revised = initial.revise(candidate, 0);
        CyclicBarrier start = new CyclicBarrier(2);
        // When
        List<Boolean> results;
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Boolean> first = executor.submit(() -> attemptRevision(start, revised));
            Future<Boolean> second = executor.submit(() -> attemptRevision(start, revised));
            results = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        }
        // Then
        Assertions.assertThat(results).containsExactlyInAnyOrder(true, false);
        Assertions.assertThat(memberRepository.findById(initial.id())).contains(revised);
        Assertions.assertThat(marketingHistory(initial.id())).containsExactly("DIRECT_MAIL:true:1", "NEWSLETTER:false:1");
    }

    private boolean attemptRevision(CyclicBarrier start, Member revised) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        try {
            memberRepository.save(revised);
            return true;
        } catch (IllegalStateException conflict) {
            return false;
        }
    }

    @Test
    @DisplayName("二つ目の同意履歴が保存できない場合は先行する会員と同意と履歴の更新も取り消す")
    void rollbackOnHistoryFailure() {
        // Given
        Member initial = registrationService.registerProvisional(identity, consent);
        Consent replacement = new Consent("v1", initial.registrationConsent().acceptedAt(), false, true);
        Member candidate = new Member.Provisional(initial.id(), initial.code(), 0, replacement);
        jdbcClient.sql("""
                INSERT INTO marketing_consent_histories (id, member_id, channel, granted, changed_at, member_version)
                VALUES (:id, :memberId, 'DIRECT_MAIL', false, CURRENT_TIMESTAMP, 1)
                """).param("id", UUID.randomUUID()).param("memberId", initial.id()).update();
        // When
        // Then
        Assertions.assertThatThrownBy(() -> memberRepository.save(initial.revise(candidate, 0)))
                .isInstanceOf(DuplicateKeyException.class);
        Assertions.assertThat(memberRepository.findById(initial.id())).contains(initial);
        Assertions.assertThat(marketingHistory(initial.id())).containsExactly("DIRECT_MAIL:false:1");
    }

    private List<String> marketingHistory(UUID memberId) {
        return jdbcClient.sql("""
                SELECT channel || ':' || granted || ':' || member_version FROM marketing_consent_histories
                WHERE member_id = :id ORDER BY member_version, channel
                """).param("id", memberId).query(String.class).list();
    }

    @Test
    @DisplayName("更新用照会で既存会員と保存済み同意を復元し存在しない会員は空を返す")
    void lockedRead() {
        // Given
        Member initial = registrationService.registerFull(identity, consent, profile);
        UUID absent = UUID.randomUUID();
        // When
        Optional<Member> locked = transaction.execute(status -> memberRepository.findByIdForUpdate(initial.id()));
        Optional<Member> missing = transaction.execute(status -> memberRepository.findByIdForUpdate(absent));
        // Then
        Assertions.assertThat(locked).contains(initial);
        Assertions.assertThat(missing).isEmpty();
    }

    @Test
    @DisplayName("読取り専用トランザクションからの更新用照会は拒否する")
    void lockInReadOnlyTransaction() {
        // Given
        Member initial = registrationService.registerProvisional(identity, consent);
        TransactionTemplate readOnly = new TransactionTemplate(transaction.getTransactionManager());
        readOnly.setReadOnly(true);
        // When
        // Then
        Assertions.assertThatIllegalStateException().isThrownBy(() ->
                readOnly.execute(status -> memberRepository.findByIdForUpdate(initial.id())));
        Assertions.assertThat(memberRepository.findById(initial.id())).contains(initial);
    }

    @Test
    @DisplayName("更新用照会のロックは別トランザクションを阻止し終了時に解放する")
    void lockContention() {
        // Given
        Member initial = registrationService.registerProvisional(identity, consent);
        TransactionTemplate contender = new TransactionTemplate(transaction.getTransactionManager());
        contender.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // When
        transaction.executeWithoutResult(status -> {
            Assertions.assertThat(memberRepository.findByIdForUpdate(initial.id())).contains(initial);
            long ownerPid = jdbcClient.sql("SELECT pg_backend_pid()").query(Long.class).single();
            Assertions.assertThatThrownBy(() -> contender.executeWithoutResult(other -> {
                long contenderPid = jdbcClient.sql("SELECT pg_backend_pid()").query(Long.class).single();
                Assertions.assertThat(contenderPid).isNotEqualTo(ownerPid);
                jdbcClient.sql("SELECT set_config('lock_timeout', '1s', true)").query(String.class).single();
                memberRepository.findByIdForUpdate(initial.id());
            })).isInstanceOf(DataAccessException.class).rootCause()
                    .isInstanceOfSatisfying(SQLException.class,
                            exception -> Assertions.assertThat(exception.getSQLState()).isEqualTo("55P03"));
        });
        // Then
        transaction.executeWithoutResult(status -> {
            jdbcClient.sql("SELECT set_config('lock_timeout', '1s', true)").query(String.class).single();
            Assertions.assertThat(memberRepository.findByIdForUpdate(initial.id())).contains(initial);
            status.setRollbackOnly();
        });
        contender.executeWithoutResult(status -> {
            jdbcClient.sql("SELECT set_config('lock_timeout', '1s', true)").query(String.class).single();
            Assertions.assertThat(memberRepository.findByIdForUpdate(initial.id())).contains(initial);
        });
        Assertions.assertThat(memberRepository.findById(initial.id())).contains(initial);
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
        Assertions.assertThat(full.id()).isEqualTo(initial.id());
        Assertions.assertThat(full.id().version()).isEqualTo(7);
        Assertions.assertThat(full.registrationConsent()).isEqualTo(initial.registrationConsent());
        Assertions.assertThat(full.code()).isEqualTo(initial.code());
        Assertions.assertThat(full.version()).isEqualTo(1);
        Assertions.assertThat(memberIdentityLinkRepository.findByIssuerAndSubject(identity.issuer(), identity.subject()))
                .contains(new MemberIdentityLink(identity.issuer(), identity.subject(), initial.id()));
    }

    @Test
    @DisplayName("既存のUUIDv4仮会員を昇格してもID、コード、登録同意を変更しない")
    void promoteLegacyMember() {
        // Given
        Member legacy = memberRepository.save(new Member.Provisional(UUID.randomUUID(), UUID.randomUUID(), 0, consent));
        memberIdentityLinkRepository.save(new MemberIdentityLink(identity.issuer(), identity.subject(), legacy.id()));
        // When
        Member.Full promoted = registrationService.promote(identity, legacy.version(), profile);
        // Then
        Assertions.assertThat(promoted).isEqualTo(legacy.promote(legacy.version(), profile));
        Assertions.assertThat(memberRepository.findById(legacy.id())).contains(promoted);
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
                SELECT COUNT(*) FROM registration_consents
                WHERE member_id = :memberId AND terms_version = 'v1' AND accepted_at > TO_TIMESTAMP(0)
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

    @Test
    @DisplayName("文字数境界の会員情報、同意、認証紐付けを実DBで保存して復元する")
    void unicodeRoundTrip() {
        // Given
        String character = "𠮷";
        Profile boundary = new Profile(character.repeat(100), character.repeat(100),
                profile.birthDate(), character.repeat(32), character.repeat(500), character.repeat(32));
        Consent boundaryConsent = new Consent(character.repeat(64), Instant.EPOCH);
        String uniqueSubjectSuffix = UUID.randomUUID().toString();
        String subject = character.repeat(255 - uniqueSubjectSuffix.length()) + uniqueSubjectSuffix;
        AuthenticatedIdentity boundaryIdentity = new AuthenticatedIdentity(character.repeat(255), subject);
        // When
        Member saved = registrationService.registerFull(boundaryIdentity, boundaryConsent, boundary);
        // Then
        Assertions.assertThat(memberRepository.findById(saved.id())).contains(saved);
        Assertions.assertThat(((Member.Full) saved).profile()).isEqualTo(boundary);
        Assertions.assertThat(saved.registrationConsent().termsVersion()).isEqualTo(boundaryConsent.termsVersion());
        Assertions.assertThat(saved.registrationConsent().acceptedAt()).isAfter(boundaryConsent.acceptedAt());
        Assertions.assertThat(memberIdentityLinkRepository.findByIssuerAndSubject(boundaryIdentity.issuer(), boundaryIdentity.subject()))
                .contains(new MemberIdentityLink(boundaryIdentity.issuer(), boundaryIdentity.subject(), saved.id()));
    }

    @Test
    @DisplayName("旧V2データの超過や空欄は移行を止め、正常な既存行と制約は名称変更後も維持する")
    void migrateExistingRows() throws Exception {
        // Given
        String migrationSchema = "member_v3_test_" + UUID.randomUUID().toString().replace("-", "");
        prepareMigration(migrationSchema);
        // When
        migrateLegacyRows(migrationConnection);
        // Then
        assertMigratedRows(migrationConnection);
    }

    private void prepareMigration(String migrationSchema) throws Exception {
        migrationConnection = dataSource.getConnection();
        migrationConnection.setAutoCommit(false);
        try (Statement statement = migrationConnection.createStatement()) {
            // 公開スキーマの稼働データを変更せずに旧版からの移行を検証するため。
            statement.execute("CREATE SCHEMA " + migrationSchema);
            statement.execute("SET LOCAL search_path TO " + migrationSchema);
            executeMigration(statement, "V1__create_member_schema.sql");
            executeMigration(statement, "V2__register_members.sql");
            statement.execute("""
                    INSERT INTO members (id, code, version, status, name, kana, birth_date, phone, address)
                    VALUES ('00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000002',
                        1, 'FULL', repeat('𠮷', 100) || ' ', 'カナ', DATE '2000-01-01', '0', '住所')
                    """);
            statement.execute("""
                    INSERT INTO registration_consent (member_id, terms_version, accepted_at)
                    VALUES ('00000000-0000-0000-0000-000000000001', repeat('v', 64), TO_TIMESTAMP(0))
                    """);
            statement.execute("""
                    INSERT INTO identity_link (issuer, subject, member_id)
                    VALUES ('issuer', repeat('𠮷', 255), '00000000-0000-0000-0000-000000000001')
                    """);
        }
    }

    private void migrateLegacyRows(Connection connection) throws Exception {
        try (Statement statement = connection.createStatement()) {
            Savepoint beforeMigration = connection.setSavepoint();
            Assertions.assertThatThrownBy(() -> executeMigration(statement, "V3__constrain_member_fields.sql"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("members.name: 1 invalid rows");
            connection.rollback(beforeMigration);
            try (ResultSet original = statement.executeQuery("SELECT CHAR_LENGTH(name) FROM members")) {
                Assertions.assertThat(original.next()).isTrue();
                Assertions.assertThat(original.getInt(1)).isEqualTo(101);
            }
            statement.execute("UPDATE members SET name = '　'");
            Savepoint beforeBlankMigration = connection.setSavepoint();
            Assertions.assertThatThrownBy(() -> executeMigration(statement, "V3__constrain_member_fields.sql"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("members.name: 1 invalid rows");
            connection.rollback(beforeBlankMigration);
            statement.execute("UPDATE members SET name = repeat('𠮷', 100)");
            executeMigration(statement, "V3__constrain_member_fields.sql");
        }
    }

    private void assertMigratedRows(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            try (ResultSet migrated = statement.executeQuery("""
                    SELECT m.name, m.version, c.terms_version, i.subject
                    FROM members m JOIN registration_consents c ON c.member_id = m.id
                    JOIN identity_links i ON i.member_id = m.id
                    """)) {
                Assertions.assertThat(migrated.next()).isTrue();
                Assertions.assertThat(migrated.getString(1)).isEqualTo("𠮷".repeat(100));
                Assertions.assertThat(migrated.getLong(2)).isEqualTo(1);
                Assertions.assertThat(migrated.getString(3)).isEqualTo("v".repeat(64));
                Assertions.assertThat(migrated.getString(4)).isEqualTo("𠮷".repeat(255));
                Assertions.assertThat(migrated.next()).isFalse();
            }
            Savepoint beforeViolation = connection.setSavepoint();
            Assertions.assertThatThrownBy(() -> statement.execute("UPDATE members SET name = repeat('𠮷', 101)"))
                    .isInstanceOf(SQLException.class);
            connection.rollback(beforeViolation);
            Savepoint beforeBlank = connection.setSavepoint();
            Assertions.assertThatThrownBy(() -> statement.execute("UPDATE members SET phone = '　'"))
                    .isInstanceOf(SQLException.class);
            connection.rollback(beforeBlank);
            Assertions.assertThatThrownBy(() -> statement.execute("UPDATE members SET version = -1"))
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    @DisplayName("販促同意履歴は会員・チャネル・版で区別され不正な履歴をDBが拒否する")
    void marketingConsentHistoryConstraints() throws Exception {
        // Given
        String schema = "member_v5_test_" + UUID.randomUUID().toString().replace("-", "");
        prepareMarketingHistoryMigration(schema);

        // When
        try (Statement statement = migrationConnection.createStatement()) {
            executeMigrationInSchema(statement, "V5__create_marketing_consent_histories.sql", schema);
        }

        // Then
        assertMarketingHistoryMigration();
    }

    private void prepareMarketingHistoryMigration(String schema) throws Exception {
        migrationConnection = dataSource.getConnection();
        migrationConnection.setAutoCommit(false);
        try (Statement statement = migrationConnection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
            statement.execute("SET LOCAL search_path TO " + schema);
            executeMigration(statement, "V1__create_member_schema.sql");
            executeMigration(statement, "V2__register_members.sql");
            executeMigration(statement, "V3__constrain_member_fields.sql");
            executeMigrationInSchema(statement, "V4__create_idempotency_records.sql", schema);
            statement.execute("""
                    INSERT INTO members (id, code, version, status) VALUES
                        ('00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000002', 1, 'PROVISIONAL'),
                        ('00000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000004', 1, 'PROVISIONAL')
                    """);
            statement.execute("""
                    INSERT INTO registration_consents (member_id, terms_version, accepted_at, newsletter, direct_mail)
                    VALUES ('00000000-0000-0000-0000-000000000001', 'v1', TO_TIMESTAMP(1), true, false)
                    """);
            statement.execute("""
                    INSERT INTO identity_links (issuer, subject, member_id)
                    VALUES ('fixture', 'subject', '00000000-0000-0000-0000-000000000001')
                    """);
            statement.execute("""
                    INSERT INTO idempotency_records
                        (actor_scope_hash, operation, key_hash, request_digest, hash_key_version,
                         member_id, result_ref, result_version, status, expires_at)
                    VALUES (repeat('a',64), 'REGISTER', repeat('b',64), repeat('c',64), 'v1',
                         '00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000001',
                         1, 'SUCCEEDED', TO_TIMESTAMP(2))
                    """);
        }
    }

    private void assertMarketingHistoryMigration() throws SQLException {
        String memberId = "00000000-0000-0000-0000-000000000001";
        String anotherId = "00000000-0000-0000-0000-000000000003";
        try (Statement statement = migrationConnection.createStatement()) {
            try (ResultSet preserved = statement.executeQuery("""
                    SELECT m.version, c.terms_version, c.accepted_at = TO_TIMESTAMP(1),
                           c.newsletter, c.direct_mail, i.subject, r.result_version
                    FROM members m JOIN registration_consents c ON c.member_id = m.id
                    JOIN identity_links i ON i.member_id = m.id
                    JOIN idempotency_records r ON r.member_id = m.id
                    """)) {
                Assertions.assertThat(preserved.next()).isTrue();
                Assertions.assertThat(preserved.getLong(1)).isEqualTo(1);
                Assertions.assertThat(preserved.getString(2)).isEqualTo("v1");
                Assertions.assertThat(preserved.getBoolean(3)).isTrue();
                Assertions.assertThat(preserved.getBoolean(4)).isTrue();
                Assertions.assertThat(preserved.getBoolean(5)).isFalse();
                Assertions.assertThat(preserved.getString(6)).isEqualTo("subject");
                Assertions.assertThat(preserved.getLong(7)).isEqualTo(1);
                Assertions.assertThat(preserved.next()).isFalse();
            }
            try (ResultSet empty = statement.executeQuery("SELECT COUNT(*) FROM marketing_consent_histories")) {
                Assertions.assertThat(empty.next()).isTrue();
                Assertions.assertThat(empty.getLong(1)).isZero();
            }
            String firstId = UUID.randomUUID().toString();
            statement.execute(history(firstId, memberId, "NEWSLETTER", "true", "TO_TIMESTAMP(1)", 1));
            statement.execute(history(UUID.randomUUID().toString(), memberId, "DIRECT_MAIL", "false", "TO_TIMESTAMP(1)", 1));
            statement.execute(history(UUID.randomUUID().toString(), memberId, "NEWSLETTER", "false", "TO_TIMESTAMP(2)", 2));
            statement.execute(history(UUID.randomUUID().toString(), anotherId, "NEWSLETTER", "true", "TO_TIMESTAMP(1)", 1));
            rejectHistory(statement, history(firstId, anotherId, "DIRECT_MAIL", "true", "TO_TIMESTAMP(1)", 1), "23505");
            rejectHistory(statement, history(UUID.randomUUID().toString(), memberId, "NEWSLETTER", "false", "TO_TIMESTAMP(2)", 1), "23505");
            rejectHistory(statement, history(UUID.randomUUID().toString(), UUID.randomUUID().toString(), "NEWSLETTER", "true", "TO_TIMESTAMP(1)", 1), "23503");
            rejectHistory(statement, history(UUID.randomUUID().toString(), memberId, "UNKNOWN", "true", "TO_TIMESTAMP(1)", 1), "23514");
            rejectHistory(statement, history(UUID.randomUUID().toString(), memberId, "newsletter", "true", "TO_TIMESTAMP(1)", 1), "23514");
            rejectHistory(statement, history(UUID.randomUUID().toString(), memberId, "DIRECT_MAIL", "true", "TO_TIMESTAMP(1)", -1), "23514");
            rejectHistory(statement, history(UUID.randomUUID().toString(), memberId, "DIRECT_MAIL", "NULL", "TO_TIMESTAMP(1)", 2), "23502");
            rejectHistory(statement, history(UUID.randomUUID().toString(), memberId, "DIRECT_MAIL", "true", "NULL", 2), "23502");
            try (ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM marketing_consent_histories")) {
                Assertions.assertThat(rows.next()).isTrue();
                Assertions.assertThat(rows.getLong(1)).isEqualTo(4);
            }
            try (ResultSet index = statement.executeQuery("""
                    SELECT indexdef FROM pg_indexes WHERE schemaname = current_schema()
                        AND tablename = 'marketing_consent_histories'
                        AND indexname = 'marketing_consent_histories_member_changed_at_idx'
                    """)) {
                Assertions.assertThat(index.next()).isTrue();
                Assertions.assertThat(index.getString(1)).endsWith("(member_id, changed_at)");
                Assertions.assertThat(index.next()).isFalse();
            }
        }
    }

    private String history(String id, String memberId, String channel, String granted, String changedAt, long version) {
        return "INSERT INTO marketing_consent_histories (id, member_id, channel, granted, changed_at, member_version) "
                + "VALUES ('%s', '%s', '%s', %s, %s, %d)".formatted(id, memberId, channel, granted, changedAt, version);
    }

    private void rejectHistory(Statement statement, String sql, String sqlState) throws SQLException {
        Savepoint before = migrationConnection.setSavepoint();
        Assertions.assertThatThrownBy(() -> statement.execute(sql))
                .isInstanceOfSatisfying(SQLException.class,
                        failure -> Assertions.assertThat(failure.getSQLState()).isEqualTo(sqlState));
        migrationConnection.rollback(before);
    }

    private void executeMigrationInSchema(Statement statement, String fileName, String schema) throws Exception {
        // V4/V5のpublic修飾だけを専用スキーマに置換し、既存public表へのDDLとデータ変更を避ける。
        String migration = new ClassPathResource("db/migration/" + fileName)
                .getContentAsString(StandardCharsets.UTF_8);
        statement.execute(migration.replace("public.", schema + "."));
    }

    @AfterEach
    void rollbackMigration() throws SQLException {
        if (migrationConnection != null) {
            try (Connection connection = migrationConnection) {
                if (!connection.getAutoCommit()) {
                    connection.rollback();
                }
            }
        }
    }

    private void executeMigration(Statement statement, String fileName) throws Exception {
        String migration = new ClassPathResource("db/migration/" + fileName)
                .getContentAsString(StandardCharsets.UTF_8);
        statement.execute(migration);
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
                       (SELECT COUNT(*) FROM registration_consents),
                       (SELECT COUNT(*) FROM identity_links)
                """).query((resultSet, rowNumber) ->
                        new Counts(resultSet.getLong(1), resultSet.getLong(2), resultSet.getLong(3))).single();
    }
}
