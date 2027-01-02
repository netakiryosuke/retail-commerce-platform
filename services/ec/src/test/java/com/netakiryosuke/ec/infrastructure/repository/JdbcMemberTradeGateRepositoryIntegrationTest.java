package com.netakiryosuke.ec.infrastructure.repository;

import com.netakiryosuke.ec.domain.entity.MemberTradeGate;
import com.netakiryosuke.ec.domain.valueobject.MemberTradeGateState;
import com.netakiryosuke.ec.infrastructure.dao.MemberTradeGateDao;
import com.netakiryosuke.ec.test.support.GuardedCartFixtureDataSource;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "EC_CART_JDBC_TEST_ISOLATED", matches = "true")
class JdbcMemberTradeGateRepositoryIntegrationTest {
    private final GuardedCartFixtureDataSource dataSource = GuardedCartFixtureDataSource.create(
            System.getenv("EC_CART_JDBC_TEST_URL"), System.getenv("EC_CART_JDBC_TEST_USER"),
            System.getenv("EC_CART_JDBC_TEST_PASSWORD"), System.getenv("EC_CART_JDBC_TEST_MARKER"));
    private final JdbcClient jdbcClient = JdbcClient.create(dataSource);
    private final JdbcMemberTradeGateRepository repository =
            new JdbcMemberTradeGateRepository(new MemberTradeGateDao(jdbcClient));
    private final TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));

    @Test
    @DisplayName("実DBの三状態・版・nullable閉鎖IDを通常照会と排他照会で復元する")
    void restoresGateSnapshots() {
        // Given
        MemberTradeGate active = new MemberTradeGate(UUID.randomUUID(), MemberTradeGateState.ACTIVE, null, 0);
        MemberTradeGate prepared = new MemberTradeGate(UUID.randomUUID(), MemberTradeGateState.PREPARED,
                UUID.randomUUID(), 11);
        MemberTradeGate closed = new MemberTradeGate(UUID.randomUUID(), MemberTradeGateState.CLOSED,
                UUID.randomUUID(), 9_007_199_254_740_991L);

        // When・Then
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            for (MemberTradeGate gate : List.of(active, prepared, closed)) {
                Assertions.assertThat(jdbcClient.sql("""
                        INSERT INTO ec.member_trade_gates (member_id, state, active_closure_id, version)
                        VALUES (:memberId, :state, :closureId, :version)
                        """)
                        .param("memberId", gate.memberId())
                        .param("state", gate.state().name())
                        .param("closureId", gate.activeClosureId())
                        .param("version", gate.version())
                        .update()).isEqualTo(1);
                Assertions.assertThat(repository.findById(gate.memberId())).contains(gate);
                Assertions.assertThat(repository.findByIdForUpdate(gate.memberId())).contains(gate);
            }
            UUID absentMemberId = UUID.randomUUID();
            Assertions.assertThat(repository.findById(absentMemberId)).isEmpty();
            Assertions.assertThat(repository.findByIdForUpdate(absentMemberId)).isEmpty();
        });
    }

    @Test
    @DisplayName("同一会員行は競合トランザクションからロックできず別会員は取得できる")
    void serializesOnlySameMember() {
        // Given
        UUID targetMemberId = UUID.randomUUID();
        UUID otherMemberId = UUID.randomUUID();
        TransactionTemplate competitor = new TransactionTemplate(new JdbcTransactionManager(dataSource));
        competitor.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.executeWithoutResult(status -> {
            for (UUID memberId : List.of(targetMemberId, otherMemberId)) {
                Assertions.assertThat(jdbcClient.sql("""
                        INSERT INTO ec.member_trade_gates (member_id, state, version)
                        VALUES (:memberId, 'ACTIVE', 0)
                        """).param("memberId", memberId).update()).isEqualTo(1);
            }
        });
        try {
            // When・Then
            transaction.executeWithoutResult(status -> {
                Assertions.assertThat(repository.findByIdForUpdate(targetMemberId)).isPresent();
                competitor.executeWithoutResult(competingStatus -> {
                    jdbcClient.sql("SET LOCAL lock_timeout = '250ms'").update();
                    Assertions.assertThat(repository.findByIdForUpdate(otherMemberId)).isPresent();
                    Assertions.assertThat(repository.findById(targetMemberId)).isPresent();
                });
                Assertions.assertThatThrownBy(() -> competitor.executeWithoutResult(competingStatus -> {
                    jdbcClient.sql("SET LOCAL lock_timeout = '250ms'").update();
                    repository.findByIdForUpdate(targetMemberId);
                })).isInstanceOf(DataAccessException.class)
                        .satisfies(failure -> Assertions.assertThat(
                                ((SQLException) ((DataAccessException) failure).getMostSpecificCause()).getSQLState())
                                .isEqualTo("55P03"));
            });
            transaction.executeWithoutResult(status ->
                    Assertions.assertThat(repository.findByIdForUpdate(targetMemberId)).isPresent());
        } finally {
            transaction.executeWithoutResult(status -> {
                for (UUID memberId : List.of(targetMemberId, otherMemberId)) {
                    jdbcClient.sql("DELETE FROM ec.member_trade_gates WHERE member_id = :memberId")
                            .param("memberId", memberId)
                            .update();
                }
            });
        }
    }
}
