package com.netakiryosuke.point.security;

import com.netakiryosuke.point.application.service.PointAccountApplicationService;
import com.netakiryosuke.point.application.service.PointTransactionNotFoundException;
import com.netakiryosuke.point.domain.entity.PointTransaction;
import com.netakiryosuke.point.domain.repository.PointTransactionRepository;
import com.netakiryosuke.point.domain.valueobject.PointTransactionKind;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig(PointAccountApplicationServiceTest.TestConfiguration.class)
class PointAccountApplicationServiceTest {
    @Autowired
    private PointAccountApplicationService service;

    @Autowired
    private PointTransactionRepository repository;

    @BeforeEach
    void resetRepository() {
        Mockito.reset(repository);
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("検証済み本人の履歴検索と照会は対象会員IDに限定する")
    void customerCanReadOnlyOwnHistory() {
        // Given
        UUID memberId = UUID.randomUUID();
        UUID transactionId = UUID.randomUUID();
        PageRequest pageable = PageRequest.of(0, 20);
        PointTransaction transaction = new PointTransaction(transactionId, memberId, PointTransactionKind.EARN,
                20, 0, 20, 0, 20, 0, 1L, Instant.EPOCH, transactionId, 1, "actor", "reason");
        authenticate(memberId, false, "SCOPE_point.read");
        Mockito.when(repository.findByMemberIdAndOccurredAtAndKind(memberId, null, null, null, pageable))
                .thenReturn(Page.empty(pageable));
        Mockito.when(repository.findByMemberIdAndId(memberId, transactionId)).thenReturn(Optional.of(transaction));
        // When・Then
        Assertions.assertThat(service.searchTransactions(memberId, null, null, null, pageable)).isEmpty();
        Assertions.assertThat(service.lookupTransaction(transactionId)).isEqualTo(transaction);
        Assertions.assertThatThrownBy(() -> service.searchTransactions(UUID.randomUUID(), null, null, null, pageable))
                .isInstanceOf(AccessDeniedException.class);
        Mockito.verify(repository).findByMemberIdAndOccurredAtAndKind(memberId, null, null, null, pageable);
        Mockito.verify(repository).findByMemberIdAndId(memberId, transactionId);
        Mockito.verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("スタッフ対象外・存在しない履歴は同じ未検出となり全件検索しない")
    void staffCanReadOnlyAuthorizedMember() {
        // Given
        UUID memberId = UUID.randomUUID();
        UUID transactionId = UUID.randomUUID();
        authenticate(memberId, true, "SCOPE_point.admin.read");
        Mockito.when(repository.findByMemberIdAndId(memberId, transactionId)).thenReturn(Optional.empty());
        // When・Then
        Assertions.assertThatThrownBy(() -> service.lookupTransaction(transactionId))
                .isInstanceOf(PointTransactionNotFoundException.class);
        Assertions.assertThatThrownBy(() -> service.searchTransactions(UUID.randomUUID(), null, null, null,
                PageRequest.of(0, 20))).isInstanceOf(AccessDeniedException.class);
        Mockito.verify(repository).findByMemberIdAndId(memberId, transactionId);
        Mockito.verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("生JWT・EC用途・主体とscopeの不一致はRepository呼出前に拒否する")
    void invalidAuthenticationIsDenied() {
        // Given
        UUID memberId = UUID.randomUUID();
        UUID transactionId = UUID.randomUUID();
        // When・Then
        SecurityContextHolder.getContext().setAuthentication(token("SCOPE_point.read"));
        Assertions.assertThatThrownBy(() -> service.lookupTransaction(transactionId)).isInstanceOf(AccessDeniedException.class);
        authenticate(memberId, false, "SCOPE_ec.point.read");
        Assertions.assertThatThrownBy(() -> service.lookupTransaction(transactionId)).isInstanceOf(AccessDeniedException.class);
        authenticate(memberId, false, "SCOPE_point.admin.read");
        Assertions.assertThatThrownBy(() -> service.lookupTransaction(transactionId)).isInstanceOf(AccessDeniedException.class);
        authenticate(memberId, true, "SCOPE_point.read");
        Assertions.assertThatThrownBy(() -> service.lookupTransaction(transactionId)).isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(repository);
    }

    private static void authenticate(UUID memberId, boolean staff, String scope) {
        SecurityContextHolder.getContext().setAuthentication(new PointHistoryAuthentication(token(scope), memberId, staff));
    }

    private static JwtAuthenticationToken token(String scope) {
        Jwt jwt = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture-subject").build();
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(scope)));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    static class TestConfiguration {
        @Bean
        PointTransactionRepository pointTransactionRepository() {
            return Mockito.mock(PointTransactionRepository.class);
        }

        @Bean
        PointAccountApplicationService pointAccountApplicationService(PointTransactionRepository repository) {
            return new PointAccountApplicationService(repository);
        }
    }
}
