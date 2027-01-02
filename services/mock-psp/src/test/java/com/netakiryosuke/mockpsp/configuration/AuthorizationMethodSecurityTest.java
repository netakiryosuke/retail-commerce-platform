package com.netakiryosuke.mockpsp.configuration;

import com.netakiryosuke.mockpsp.application.exception.CaptureNotFoundException;
import com.netakiryosuke.mockpsp.application.port.CaptureIdGenerator;
import com.netakiryosuke.mockpsp.application.port.PspOperationDigester;
import com.netakiryosuke.mockpsp.application.service.AuthorizationApplicationService;
import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationVoid;
import com.netakiryosuke.mockpsp.domain.entity.Capture;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.repository.PspOperationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationId;
import com.netakiryosuke.mockpsp.domain.valueobject.AuthorizationState;
import com.netakiryosuke.mockpsp.domain.valueobject.CaptureId;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantAttemptId;
import com.netakiryosuke.mockpsp.domain.valueobject.Money;
import com.netakiryosuke.mockpsp.domain.valueobject.FailureCode;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationDecision;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationOutcome;
import com.netakiryosuke.mockpsp.domain.valueobject.OperationState;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.application.port.AuthorizationIdGenerator;
import com.netakiryosuke.mockpsp.application.port.MockVerificationTokenVerifier;
import com.netakiryosuke.mockpsp.domain.repository.PaymentCustomerRepository;
import com.netakiryosuke.mockpsp.domain.repository.MockVerificationRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.SimpleTransactionStatus;

@SpringJUnitConfig(AuthorizationMethodSecurityTest.TestConfiguration.class)
class AuthorizationMethodSecurityTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final String ISSUER = "https://example.invalid/realms/m2m";
    private static final String MERCHANT = "fixture-merchant";

    @Autowired
    private AuthorizationApplicationService service;

    @Autowired
    private AuthorizationRepository repository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void prepare() {
        Mockito.reset(repository, transactionManager);
        Mockito.when(transactionManager.getTransaction(ArgumentMatchers.any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("検索は認証済み商店だけを照会し結果未観測なら空一覧")
    void searchMerchant() {
        // Given
        authenticate("psp.authorization.read");
        MerchantAttemptId attemptId = new MerchantAttemptId(UUID.fromString("00000000-0000-7000-8000-000000000002"));
        Mockito.when(repository.findByMerchantIdAndMerchantAttemptId(MERCHANT, attemptId)).thenReturn(Optional.empty());
        // When
        List<Authorization> result = service.search(attemptId);
        // Then
        Assertions.assertThat(result).isEmpty();
        Mockito.verify(repository).findByMerchantIdAndMerchantAttemptId(MERCHANT, attemptId);
        Mockito.verify(transactionManager).getTransaction(ArgumentMatchers.argThat(TransactionDefinition::isReadOnly));
    }

    @Test
    @DisplayName("lookupは認証済み商店だけを照会し対象がなければ非公開")
    void lookupMerchant() {
        // Given
        authenticate("psp.authorization.read");
        AuthorizationId id = new AuthorizationId(UUID.fromString("00000000-0000-7000-8000-000000000001"));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, id)).thenReturn(Optional.empty());
        // When
        Throwable failure = Assertions.catchThrowable(() -> service.lookup(id));
        // Then
        Assertions.assertThat(failure).hasMessage("Authorization not found");
        Mockito.verify(repository).findByMerchantIdAndId(MERCHANT, id);
    }

    @Test
    @DisplayName("未認証または別操作scopeではRepositoryもTXも呼ばない")
    void deniedBeforeTransaction() {
        // Given
        MerchantAttemptId attemptId = new MerchantAttemptId(UUID.fromString("00000000-0000-7000-8000-000000000002"));
        // When
        Throwable unauthenticated = Assertions.catchThrowable(() -> service.search(attemptId));
        authenticate("psp.capture.read");
        Throwable wrongScope = Assertions.catchThrowable(() -> service.search(attemptId));
        // Then
        Assertions.assertThat(unauthenticated).isInstanceOf(AuthenticationException.class);
        Assertions.assertThat(wrongScope).isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(repository, transactionManager);
    }

    @Test
    @DisplayName("PSP以外の認証型は正しいscopeでもTX開始前に拒否する")
    void rejectsWrongAuthenticationType() {
        // Given
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture-sub").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token,
                List.of(new SimpleGrantedAuthority("SCOPE_psp.authorization.read"))));
        Authorization authorization = pending(MERCHANT, NOW, NOW.plusSeconds(60));
        // When
        Throwable searchFailure = Assertions.catchThrowable(() -> service.search(authorization.merchantAttemptId()));
        Throwable lookupFailure = Assertions.catchThrowable(() -> service.lookup(authorization.id()));
        // Then
        Assertions.assertThat(searchFailure).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(lookupFailure).isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(repository, transactionManager);
    }

    @Test
    @DisplayName("検索は確定時刻ちょうどで確定済みDomainを返し元の状態を書き換えない")
    void searchResolvesAtEffectiveTime() {
        // Given
        authenticate("psp.authorization.read");
        Authorization pending = pending(MERCHANT, NOW, NOW.plusSeconds(60));
        Mockito.when(repository.findByMerchantIdAndMerchantAttemptId(MERCHANT, pending.merchantAttemptId()))
                .thenReturn(Optional.of(pending));
        // When
        List<Authorization> result = service.search(pending.merchantAttemptId());
        // Then
        Assertions.assertThat(result).containsExactly(pending.resolve(NOW));
        Assertions.assertThat(result.getFirst().state()).isEqualTo(AuthorizationState.AUTHORIZED);
        Assertions.assertThat(pending.state()).isEqualTo(AuthorizationState.PENDING);
        Mockito.verify(repository).findByMerchantIdAndMerchantAttemptId(MERCHANT, pending.merchantAttemptId());
        Mockito.verifyNoMoreInteractions(repository);
        Mockito.verify(transactionManager).getTransaction(ArgumentMatchers.argThat(
                definition -> definition.isReadOnly()
                        && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_REPEATABLE_READ));
    }

    @Test
    @DisplayName("lookupは未確定結果と期限ちょうどの失効をそれぞれDomainで返す")
    void lookupResolvesExpiryBoundary() {
        // Given
        authenticate("psp.authorization.read");
        Authorization future = pending(MERCHANT, NOW.plusSeconds(1), NOW.plusSeconds(61));
        Authorization expired = pending(MERCHANT, NOW.minusSeconds(60), NOW);
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, future.id()))
                .thenReturn(Optional.of(future), Optional.of(expired));
        // When
        Authorization pending = service.lookup(future.id());
        Authorization resolved = service.lookup(expired.id());
        // Then
        Assertions.assertThat(pending).isEqualTo(future);
        Assertions.assertThat(resolved).isEqualTo(expired.resolve(NOW));
        Assertions.assertThat(resolved.state()).isEqualTo(AuthorizationState.EXPIRED);
        Mockito.verify(repository, Mockito.times(2)).findByMerchantIdAndId(MERCHANT, future.id());
        Mockito.verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("Repositoryが違う商店・試行ID・オーソリIDを返しても非公開")
    void rejectsMismatchedRepositoryResults() {
        // Given
        authenticate("psp.authorization.read");
        Authorization otherMerchant = pending("other-merchant", NOW, NOW.plusSeconds(60));
        Authorization own = pending(MERCHANT, NOW, NOW.plusSeconds(60));
        MerchantAttemptId otherAttempt = new MerchantAttemptId(UUID.fromString("00000000-0000-7000-8000-000000000009"));
        AuthorizationId otherId = new AuthorizationId(UUID.fromString("00000000-0000-7000-8000-000000000008"));
        Mockito.when(repository.findByMerchantIdAndMerchantAttemptId(MERCHANT, own.merchantAttemptId()))
                .thenReturn(Optional.of(otherMerchant));
        Mockito.when(repository.findByMerchantIdAndMerchantAttemptId(MERCHANT, otherAttempt)).thenReturn(Optional.of(own));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, own.id())).thenReturn(Optional.of(otherMerchant));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, otherId)).thenReturn(Optional.of(own));
        // When
        Throwable searchMerchantFailure = Assertions.catchThrowable(() -> service.search(own.merchantAttemptId()));
        Throwable searchAttemptFailure = Assertions.catchThrowable(() -> service.search(otherAttempt));
        Throwable lookupMerchantFailure = Assertions.catchThrowable(() -> service.lookup(own.id()));
        Throwable lookupIdFailure = Assertions.catchThrowable(() -> service.lookup(otherId));
        // Then
        Assertions.assertThat(searchMerchantFailure).hasMessage("Stored authorization scope mismatch");
        Assertions.assertThat(searchAttemptFailure).hasMessage("Stored authorization scope mismatch");
        Assertions.assertThat(lookupMerchantFailure).hasMessage("Stored authorization scope mismatch");
        Assertions.assertThat(lookupIdFailure).hasMessage("Stored authorization scope mismatch");
    }

    @Test
    @DisplayName("取消結果照会は予定結果を保存せず実効時刻の取消Domainを返す")
    void lookupVoidResolvesEffectiveTime() {
        // Given
        authenticate("psp.authorization.read");
        Authorization authorized = pending(MERCHANT, NOW.minusSeconds(120), NOW.plusSeconds(60))
                .resolve(NOW.minusSeconds(60));
        Authorization future = authorized.beginVoid(new OperationDecision(OperationOutcome.SUCCEEDED,
                NOW.plusSeconds(1), null), NOW.minusSeconds(30));
        Authorization ready = authorized.beginVoid(new OperationDecision(OperationOutcome.SUCCEEDED,
                NOW, null), NOW.minusSeconds(30));
        Authorization failed = authorized.beginVoid(new OperationDecision(OperationOutcome.FAILED,
                NOW, FailureCode.OPERATION_FAILED), NOW.minusSeconds(30));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, authorized.id()))
                .thenReturn(Optional.of(future), Optional.of(ready), Optional.of(failed));
        // When
        AuthorizationVoid pendingVoid = service.lookupVoid(authorized.id());
        AuthorizationVoid resolvedVoid = service.lookupVoid(authorized.id());
        AuthorizationVoid failedVoid = service.lookupVoid(authorized.id());
        // Then
        Assertions.assertThat(pendingVoid.state()).isEqualTo(OperationState.PENDING);
        Assertions.assertThat(pendingVoid.completedAt()).isNull();
        Assertions.assertThat(pendingVoid.failureCode()).isNull();
        Assertions.assertThat(resolvedVoid).isEqualTo(ready.resolve(NOW).authorizationVoid());
        Assertions.assertThat(resolvedVoid.state()).isEqualTo(OperationState.SUCCEEDED);
        Assertions.assertThat(resolvedVoid.completedAt()).isEqualTo(NOW);
        Assertions.assertThat(failedVoid.state()).isEqualTo(OperationState.FAILED);
        Assertions.assertThat(failedVoid.failureCode()).isEqualTo(FailureCode.OPERATION_FAILED);
        Assertions.assertThat(ready.authorizationVoid().state()).isEqualTo(OperationState.PENDING);
        Mockito.verify(repository, Mockito.times(3)).findByMerchantIdAndId(MERCHANT, authorized.id());
        Mockito.verifyNoMoreInteractions(repository);
        Mockito.verify(transactionManager, Mockito.times(3)).getTransaction(ArgumentMatchers.argThat(
                definition -> definition.isReadOnly()
                        && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_REPEATABLE_READ));
    }

    @Test
    @DisplayName("取消未観測と商店範囲に存在しない与信は同じ非公開結果")
    void lookupVoidNotObserved() {
        // Given
        authenticate("psp.authorization.read");
        Authorization authorized = pending(MERCHANT, NOW.minusSeconds(120), NOW.plusSeconds(60)).resolve(NOW);
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, authorized.id()))
                .thenReturn(Optional.empty(), Optional.of(authorized));
        // When
        Throwable missingAuthorization = Assertions.catchThrowable(() -> service.lookupVoid(authorized.id()));
        Throwable missingVoid = Assertions.catchThrowable(() -> service.lookupVoid(authorized.id()));
        // Then
        Assertions.assertThat(missingAuthorization).hasMessage("Authorization void not found");
        Assertions.assertThat(missingVoid).isExactlyInstanceOf(missingAuthorization.getClass())
                .hasMessage("Authorization void not found");
        Mockito.verify(repository, Mockito.times(2)).findByMerchantIdAndId(MERCHANT, authorized.id());
        Mockito.verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("取消結果照会は別商店や別の与信IDのRepository結果を拒否する")
    void lookupVoidRejectsMismatchedResults() {
        // Given
        authenticate("psp.authorization.read");
        Authorization own = pending(MERCHANT, NOW, NOW.plusSeconds(60));
        Authorization other = pending("other-merchant", NOW, NOW.plusSeconds(60));
        AuthorizationId otherId = new AuthorizationId(UUID.fromString("00000000-0000-7000-8000-000000000008"));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, own.id())).thenReturn(Optional.of(other));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, otherId)).thenReturn(Optional.of(own));
        // When
        Throwable merchantFailure = Assertions.catchThrowable(() -> service.lookupVoid(own.id()));
        Throwable idFailure = Assertions.catchThrowable(() -> service.lookupVoid(otherId));
        // Then
        Assertions.assertThat(merchantFailure).hasMessage("Stored authorization scope mismatch");
        Assertions.assertThat(idFailure).hasMessage("Stored authorization scope mismatch");
    }

    @Test
    @DisplayName("取消結果照会は未認証・取消のみscope・PSP以外の認証型をTX前に拒否する")
    void lookupVoidDeniedBeforeTransaction() {
        // Given
        AuthorizationId id = new AuthorizationId(UUID.fromString("00000000-0000-7000-8000-000000000001"));
        // When
        Throwable unauthenticated = Assertions.catchThrowable(() -> service.lookupVoid(id));
        authenticate("psp.void");
        Throwable wrongScope = Assertions.catchThrowable(() -> service.lookupVoid(id));
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture-sub").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token,
                List.of(new SimpleGrantedAuthority("SCOPE_psp.authorization.read"))));
        Throwable wrongType = Assertions.catchThrowable(() -> service.lookupVoid(id));
        // Then
        Assertions.assertThat(unauthenticated).isInstanceOf(AuthenticationException.class);
        Assertions.assertThat(wrongScope).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(wrongType).isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(repository, transactionManager);
    }

    @Test
    @DisplayName("売上確定検索は実受付時刻を維持し期限跨ぎの予定結果を副作用なしに解決する")
    void searchCapturesResolvesEffectiveTime() {
        // Given
        authenticate("psp.capture.read");
        Authorization authorized = pending(MERCHANT, NOW.minusSeconds(120), NOW.minusSeconds(1))
                .resolve(NOW.minusSeconds(60));
        CaptureId captureId = new CaptureId(UUID.fromString("00000000-0000-7000-8000-000000000004"));
        Instant acceptedAt = NOW.minusSeconds(30);
        Authorization future = authorized.beginCapture(captureId, authorized.amount(),
                new OperationDecision(OperationOutcome.SUCCEEDED, NOW.plusSeconds(1), null), acceptedAt);
        Authorization ready = authorized.beginCapture(captureId, authorized.amount(),
                new OperationDecision(OperationOutcome.SUCCEEDED, NOW, null), acceptedAt);
        Authorization failed = authorized.beginCapture(captureId, authorized.amount(),
                new OperationDecision(OperationOutcome.FAILED, NOW, FailureCode.OPERATION_FAILED), acceptedAt);
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, authorized.id()))
                .thenReturn(Optional.of(future), Optional.of(ready), Optional.of(failed));
        // When
        List<Capture> pendingCaptures = service.searchCaptures(authorized.id());
        List<Capture> resolvedCaptures = service.searchCaptures(authorized.id());
        List<Capture> failedCaptures = service.searchCaptures(authorized.id());
        // Then
        Assertions.assertThat(pendingCaptures).containsExactly(future.capture());
        Assertions.assertThat(pendingCaptures.getFirst().completedAt()).isNull();
        Assertions.assertThat(pendingCaptures.getFirst().failureCode()).isNull();
        Assertions.assertThat(resolvedCaptures).containsExactly(ready.resolve(NOW).capture());
        Assertions.assertThat(resolvedCaptures.getFirst().state()).isEqualTo(OperationState.SUCCEEDED);
        Assertions.assertThat(resolvedCaptures.getFirst().acceptedAt()).isEqualTo(acceptedAt);
        Assertions.assertThat(resolvedCaptures.getFirst().completedAt()).isEqualTo(NOW);
        Assertions.assertThat(failedCaptures).containsExactly(failed.resolve(NOW).capture());
        Assertions.assertThat(failedCaptures.getFirst().state()).isEqualTo(OperationState.FAILED);
        Assertions.assertThat(failedCaptures.getFirst().failureCode()).isEqualTo(FailureCode.OPERATION_FAILED);
        Assertions.assertThat(ready.capture().state()).isEqualTo(OperationState.PENDING);
        Mockito.verify(repository, Mockito.times(3)).findByMerchantIdAndId(MERCHANT, authorized.id());
        Mockito.verifyNoMoreInteractions(repository);
        Mockito.verify(transactionManager, Mockito.times(3)).getTransaction(ArgumentMatchers.argThat(
                definition -> definition.isReadOnly()
                        && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_REPEATABLE_READ));
    }

    @Test
    @DisplayName("売上確定検索は与信不存在と売上確定未観測を同じ空一覧で返す")
    void searchCapturesNotObserved() {
        // Given
        authenticate("psp.capture.read");
        Authorization authorized = pending(MERCHANT, NOW.minusSeconds(120), NOW.plusSeconds(60)).resolve(NOW);
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, authorized.id()))
                .thenReturn(Optional.empty(), Optional.of(authorized));
        // When
        List<Capture> missingAuthorization = service.searchCaptures(authorized.id());
        List<Capture> missingCapture = service.searchCaptures(authorized.id());
        // Then
        Assertions.assertThat(missingAuthorization).isEmpty();
        Assertions.assertThat(missingCapture).isEmpty();
        Mockito.verify(repository, Mockito.times(2)).findByMerchantIdAndId(MERCHANT, authorized.id());
        Mockito.verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("売上確定検索は別商店・別与信IDのRepository結果を返却しない")
    void searchCapturesRejectsMismatchedResults() {
        // Given
        authenticate("psp.capture.read");
        Authorization own = pending(MERCHANT, NOW, NOW.plusSeconds(60));
        Authorization other = pending("other-merchant", NOW, NOW.plusSeconds(60));
        AuthorizationId otherId = new AuthorizationId(UUID.fromString("00000000-0000-7000-8000-000000000008"));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, own.id())).thenReturn(Optional.of(other));
        Mockito.when(repository.findByMerchantIdAndId(MERCHANT, otherId)).thenReturn(Optional.of(own));
        // When
        Throwable merchantFailure = Assertions.catchThrowable(() -> service.searchCaptures(own.id()));
        Throwable idFailure = Assertions.catchThrowable(() -> service.searchCaptures(otherId));
        // Then
        Assertions.assertThat(merchantFailure).hasMessage("Stored authorization scope mismatch");
        Assertions.assertThat(idFailure).hasMessage("Stored authorization scope mismatch");
    }

    @Test
    @DisplayName("売上確定検索は未認証・与信照会・売上確定実行のみscope・別認証型をTX前に拒否する")
    void searchCapturesDeniedBeforeTransaction() {
        // Given
        AuthorizationId id = new AuthorizationId(UUID.fromString("00000000-0000-7000-8000-000000000001"));
        // When
        Throwable unauthenticated = Assertions.catchThrowable(() -> service.searchCaptures(id));
        authenticate("psp.authorization.read");
        Throwable authorizationScope = Assertions.catchThrowable(() -> service.searchCaptures(id));
        authenticate("psp.capture");
        Throwable captureScope = Assertions.catchThrowable(() -> service.searchCaptures(id));
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture-sub").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token,
                List.of(new SimpleGrantedAuthority("SCOPE_psp.capture.read"))));
        Throwable wrongType = Assertions.catchThrowable(() -> service.searchCaptures(id));
        // Then
        Assertions.assertThat(unauthenticated).isInstanceOf(AuthenticationException.class);
        Assertions.assertThat(authorizationScope).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(captureScope).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(wrongType).isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(repository, transactionManager);
    }

    @Test
    @DisplayName("売上確定照会は実受付を維持し期限跨ぎの確定と失敗を副作用なく解決する")
    void lookupCaptureResolvesEffectiveTime() {
        // Given
        authenticate("psp.capture.read");
        Authorization authorized = pending(MERCHANT, NOW.minusSeconds(120), NOW.minusSeconds(1))
                .resolve(NOW.minusSeconds(60));
        CaptureId captureId = new CaptureId(UUID.fromString("00000000-0000-7000-8000-000000000004"));
        Instant acceptedAt = NOW.minusSeconds(30);
        Authorization future = authorized.beginCapture(captureId, authorized.amount(),
                new OperationDecision(OperationOutcome.SUCCEEDED, NOW.plusSeconds(1), null), acceptedAt);
        Authorization ready = authorized.beginCapture(captureId, authorized.amount(),
                new OperationDecision(OperationOutcome.SUCCEEDED, NOW, null), acceptedAt);
        Authorization failed = authorized.beginCapture(captureId, authorized.amount(),
                new OperationDecision(OperationOutcome.FAILED, NOW, FailureCode.OPERATION_FAILED), acceptedAt);
        Mockito.when(repository.findByMerchantIdAndCaptureId(MERCHANT, captureId))
                .thenReturn(Optional.of(future), Optional.of(ready), Optional.of(failed));
        // When
        Capture pendingCapture = service.lookupCapture(captureId);
        Capture resolvedCapture = service.lookupCapture(captureId);
        Capture failedCapture = service.lookupCapture(captureId);
        // Then
        Assertions.assertThat(pendingCapture).isEqualTo(future.capture());
        Assertions.assertThat(pendingCapture.state()).isEqualTo(OperationState.PENDING);
        Assertions.assertThat(pendingCapture.completedAt()).isNull();
        Assertions.assertThat(pendingCapture.failureCode()).isNull();
        Assertions.assertThat(resolvedCapture).isEqualTo(ready.resolve(NOW).capture());
        Assertions.assertThat(resolvedCapture.state()).isEqualTo(OperationState.SUCCEEDED);
        Assertions.assertThat(resolvedCapture.acceptedAt()).isEqualTo(acceptedAt);
        Assertions.assertThat(resolvedCapture.completedAt()).isEqualTo(NOW);
        Assertions.assertThat(failedCapture).isEqualTo(failed.resolve(NOW).capture());
        Assertions.assertThat(failedCapture.state()).isEqualTo(OperationState.FAILED);
        Assertions.assertThat(failedCapture.failureCode()).isEqualTo(FailureCode.OPERATION_FAILED);
        Assertions.assertThat(ready.capture().state()).isEqualTo(OperationState.PENDING);
        Mockito.verify(repository, Mockito.times(3)).findByMerchantIdAndCaptureId(MERCHANT, captureId);
        Mockito.verifyNoMoreInteractions(repository);
        Mockito.verify(transactionManager, Mockito.times(3)).getTransaction(ArgumentMatchers.argThat(
                definition -> definition.isReadOnly()
                        && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_REPEATABLE_READ));
    }

    @Test
    @DisplayName("売上確定照会は商店内に観測されないIDを非公開とする")
    void lookupCaptureNotObserved() {
        // Given
        authenticate("psp.capture.read");
        CaptureId captureId = new CaptureId(UUID.fromString("00000000-0000-7000-8000-000000000004"));
        Mockito.when(repository.findByMerchantIdAndCaptureId(MERCHANT, captureId)).thenReturn(Optional.empty());
        // When
        Throwable missing = Assertions.catchThrowable(() -> service.lookupCapture(captureId));
        // Then
        Assertions.assertThat(missing).isExactlyInstanceOf(CaptureNotFoundException.class).hasMessage("Capture not found");
        Mockito.verify(repository).findByMerchantIdAndCaptureId(MERCHANT, captureId);
        Mockito.verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("売上確定照会は別商店・別売上確定ID・子取引欠落のRepository結果を拒否する")
    void lookupCaptureRejectsMismatchedResults() {
        // Given
        authenticate("psp.capture.read");
        Authorization own = pending(MERCHANT, NOW.minusSeconds(60), NOW.plusSeconds(60)).resolve(NOW);
        Authorization other = pending("other-merchant", NOW.minusSeconds(60), NOW.plusSeconds(60)).resolve(NOW);
        CaptureId requested = new CaptureId(UUID.fromString("00000000-0000-7000-8000-000000000004"));
        CaptureId different = new CaptureId(UUID.fromString("00000000-0000-7000-8000-000000000005"));
        OperationDecision decision = new OperationDecision(OperationOutcome.SUCCEEDED, NOW.plusSeconds(1), null);
        Authorization foreignCapture = other.beginCapture(requested, other.amount(), decision, NOW);
        Authorization differentCapture = own.beginCapture(different, own.amount(), decision, NOW);
        Mockito.when(repository.findByMerchantIdAndCaptureId(MERCHANT, requested))
                .thenReturn(Optional.of(foreignCapture), Optional.of(differentCapture), Optional.of(own));
        // When
        Throwable merchantFailure = Assertions.catchThrowable(() -> service.lookupCapture(requested));
        Throwable idFailure = Assertions.catchThrowable(() -> service.lookupCapture(requested));
        Throwable childFailure = Assertions.catchThrowable(() -> service.lookupCapture(requested));
        // Then
        Assertions.assertThat(merchantFailure).isInstanceOf(IllegalStateException.class).hasMessage("Stored capture scope mismatch");
        Assertions.assertThat(idFailure).isInstanceOf(IllegalStateException.class).hasMessage("Stored capture scope mismatch");
        Assertions.assertThat(childFailure).isInstanceOf(IllegalStateException.class).hasMessage("Stored capture scope mismatch");
        Mockito.verify(repository, Mockito.times(3)).findByMerchantIdAndCaptureId(MERCHANT, requested);
        Mockito.verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("売上確定照会は未認証・与信照会・売上確定実行のみscope・別認証型をTX前に拒否する")
    void lookupCaptureDeniedBeforeTransaction() {
        // Given
        CaptureId captureId = new CaptureId(UUID.fromString("00000000-0000-7000-8000-000000000004"));
        // When
        Throwable unauthenticated = Assertions.catchThrowable(() -> service.lookupCapture(captureId));
        authenticate("psp.authorization.read");
        Throwable authorizationScope = Assertions.catchThrowable(() -> service.lookupCapture(captureId));
        authenticate("psp.capture");
        Throwable captureScope = Assertions.catchThrowable(() -> service.lookupCapture(captureId));
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256").subject("fixture-sub").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token,
                List.of(new SimpleGrantedAuthority("SCOPE_psp.capture.read"))));
        Throwable wrongType = Assertions.catchThrowable(() -> service.lookupCapture(captureId));
        // Then
        Assertions.assertThat(unauthenticated).isInstanceOf(AuthenticationException.class);
        Assertions.assertThat(authorizationScope).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(captureScope).isInstanceOf(AccessDeniedException.class);
        Assertions.assertThat(wrongType).isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(repository, transactionManager);
    }

    private static Authorization pending(String merchant, Instant effectiveAt, Instant expiresAt) {
        return new Authorization(new AuthorizationId(UUID.fromString("00000000-0000-7000-8000-000000000001")),
                new PaymentMethodId(UUID.fromString("00000000-0000-7000-8000-000000000003")),
                merchant, new MerchantAttemptId(UUID.fromString("00000000-0000-7000-8000-000000000002")),
                new Money(100, Money.Currency.JPY), AuthorizationState.PENDING,
                AuthorizationDecision.authorized(effectiveAt, Duration.between(effectiveAt, expiresAt)),
                null, 0, null, null);
    }

    private static void authenticate(String scope) {
        PspTokenPolicy policy = new PspTokenPolicy(new PspSecurityProperties(true, ISSUER,
                ISSUER + "/protocol/openid-connect/certs", "fixture-sub", MERCHANT), Clock.fixed(NOW, ZoneOffset.UTC));
        Jwt token = Jwt.withTokenValue("fixture-token").header("alg", "RS256")
                .issuer(ISSUER).subject("fixture-sub").audience(List.of("psp-api"))
                .claim("azp", "ec-psp").claim("typ", "Bearer").claim("scope", scope)
                .issuedAt(NOW.minusSeconds(1)).expiresAt(NOW.plusSeconds(299)).build();
        SecurityContextHolder.getContext().setAuthentication(policy.authenticate(token));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    @EnableTransactionManagement
    static class TestConfiguration {
        @Bean
        AuthorizationRepository repository() {
            return Mockito.mock(AuthorizationRepository.class);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return Mockito.mock(PlatformTransactionManager.class);
        }

        @Bean
        AuthorizationApplicationService service(AuthorizationRepository repository,
                ObjectProvider<PspOperationDigester> digester, ObjectProvider<CaptureIdGenerator> generator) {
            return new AuthorizationApplicationService(repository, Clock.fixed(NOW, ZoneOffset.UTC),
                    Mockito.mock(PspOperationRepository.class), digester, generator, Mockito.mock(PaymentCustomerRepository.class),
                    Mockito.mock(MockVerificationRepository.class), new StaticListableBeanFactory().getBeanProvider(AuthorizationIdGenerator.class),
                    new StaticListableBeanFactory().getBeanProvider(MockVerificationTokenVerifier.class),
                    new PspAuthorizationProperties(Duration.ofDays(7)));
        }
    }
}
