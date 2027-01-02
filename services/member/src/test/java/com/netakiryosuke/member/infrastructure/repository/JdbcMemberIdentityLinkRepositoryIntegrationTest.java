package com.netakiryosuke.member.infrastructure.repository;

import com.netakiryosuke.member.domain.entity.MemberIdentityLink;
import com.netakiryosuke.member.infrastructure.dao.MemberIdentityLinkDao;
import com.netakiryosuke.member.test.support.GuardedMemberIdempotencyFixtureDataSource;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "MEMBER_IDEMPOTENCY_TEST_MARKER", matches = "[0-9a-f]{64}")
class JdbcMemberIdentityLinkRepositoryIntegrationTest {
    private final GuardedMemberIdempotencyFixtureDataSource dataSource = GuardedMemberIdempotencyFixtureDataSource.create(
            System.getenv("MEMBER_IDEMPOTENCY_TEST_URL"), System.getenv("MEMBER_IDEMPOTENCY_TEST_USER"),
            System.getenv("MEMBER_IDEMPOTENCY_TEST_PASSWORD"), System.getenv("MEMBER_IDEMPOTENCY_TEST_MARKER"));
    private final JdbcClient jdbcClient = JdbcClient.create(dataSource);
    private final JdbcMemberIdentityLinkRepository repository = new JdbcMemberIdentityLinkRepository(
            new MemberIdentityLinkDao(jdbcClient));
    private final TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));

    @Test
    @DisplayName("会員IDの逆引きは発行者と主体の組を正確に復元し別会員・対応欠落と混同しない")
    void findByMemberIdFromPostgres() {
        // Given
        String subject = UUID.randomUUID().toString();
        MemberIdentityLink first = new MemberIdentityLink("https://first.example.test/realms/customer", subject,
                UUID.randomUUID());
        MemberIdentityLink second = new MemberIdentityLink("https://second.example.test/realms/customer", subject,
                UUID.randomUUID());
        MemberIdentityLink third = new MemberIdentityLink(first.issuer(), UUID.randomUUID().toString(),
                UUID.randomUUID());
        UUID unlinkedMemberId = UUID.randomUUID();
        UUID missingMemberId = UUID.randomUUID();

        transaction.executeWithoutResult(status -> {
            insertMember(first.memberId());
            insertMember(second.memberId());
            insertMember(third.memberId());
            insertMember(unlinkedMemberId);
            repository.save(first);
            repository.save(second);
            repository.save(third);

            // When
            Optional<MemberIdentityLink> firstResult = repository.findByMemberId(first.memberId());
            Optional<MemberIdentityLink> secondResult = repository.findByMemberId(second.memberId());
            Optional<MemberIdentityLink> thirdResult = repository.findByMemberId(third.memberId());
            Optional<MemberIdentityLink> unlinkedResult = repository.findByMemberId(unlinkedMemberId);
            Optional<MemberIdentityLink> missingResult = repository.findByMemberId(missingMemberId);

            // Then
            Assertions.assertThat(firstResult).contains(first);
            Assertions.assertThat(secondResult).contains(second);
            Assertions.assertThat(thirdResult).contains(third);
            Assertions.assertThat(unlinkedResult).isEmpty();
            Assertions.assertThat(missingResult).isEmpty();
            status.setRollbackOnly();
        });
    }

    private void insertMember(UUID memberId) {
        jdbcClient.sql("""
                INSERT INTO public.members (id, code, status, version)
                VALUES (:memberId, :code, 'PROVISIONAL', 0)
                """)
                .param("memberId", memberId)
                .param("code", UUID.randomUUID())
                .update();
    }
}
