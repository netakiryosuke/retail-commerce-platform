package com.netakiryosuke.mockpsp.application.service;

import com.netakiryosuke.mockpsp.domain.entity.Authorization;
import com.netakiryosuke.mockpsp.domain.entity.AuthorizationAcceptance;
import com.netakiryosuke.mockpsp.domain.entity.Capture;
import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.entity.PspOperation;
import com.netakiryosuke.mockpsp.domain.repository.AuthorizationRepository;
import com.netakiryosuke.mockpsp.domain.repository.PaymentCustomerRepository;
import com.netakiryosuke.mockpsp.domain.repository.MockVerificationRepository;
import com.netakiryosuke.mockpsp.domain.repository.PspOperationRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.PspOperationType;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthorizationPersistenceApplicationService {
    private final AuthorizationRepository authorizationRepository;
    private final PaymentCustomerRepository paymentCustomerRepository;
    private final MockVerificationRepository mockVerificationRepository;
    private final PspOperationRepository pspOperationRepository;

    public AuthorizationPersistenceApplicationService(AuthorizationRepository authorizationRepository,
            PaymentCustomerRepository paymentCustomerRepository, MockVerificationRepository mockVerificationRepository,
            PspOperationRepository pspOperationRepository) {
        this.authorizationRepository = authorizationRepository;
        this.paymentCustomerRepository = paymentCustomerRepository;
        this.mockVerificationRepository = mockVerificationRepository;
        this.pspOperationRepository = pspOperationRepository;
    }

    // 認証済み業務処理から渡される内部永続化候補のみを扱う。認証・token検証自体は後続の業務入口の責務。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void insert(AuthorizationAcceptance acceptance, PspOperation authorizationOperation) {
        Authorization authorization = acceptance.authorization();
        requireOperation(authorizationOperation, authorization.merchantId(), PspOperationType.AUTHORIZE,
                authorization.id().value(), acceptance.acceptedAt());
        requireTimestamp(authorizationOperation.createdAt());
        PaymentCustomer paymentCustomer = paymentCustomerRepository.findActiveForUpdate(authorization.merchantId(),
                authorization.paymentMethodId()).orElseThrow(() -> new IllegalStateException("Payment method not active or not owned by merchant"));
        MockVerification verification = mockVerificationRepository.findForUpdate(acceptance.consumedVerification().id(),
                authorization.paymentMethodId()).orElseThrow(() -> new IllegalStateException("Verification is unavailable"));
        AuthorizationAcceptance expected = Authorization.accept(authorization.id(), paymentCustomer,
                authorization.merchantId(), authorization.paymentMethodId(), authorization.merchantAttemptId(),
                authorization.amount(), verification, authorization.decision(), acceptance.acceptedAt());
        if (!expected.equals(acceptance)) {
            throw new IllegalArgumentException("Authorization acceptance differs from stored domain state");
        }
        mockVerificationRepository.consume(expected.consumedVerification(), expected.acceptedAt());
        authorizationRepository.insert(expected.authorization());
        pspOperationRepository.insert(authorizationOperation);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void update(Authorization authorization, long expectedVersion, Instant observedAt) {
        updateAuthorization(authorization, expectedVersion, observedAt, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void update(Authorization authorization, long expectedVersion, Instant observedAt, PspOperation newOperation) {
        updateAuthorization(authorization, expectedVersion, observedAt, Objects.requireNonNull(newOperation));
    }

    private void updateAuthorization(Authorization authorization, long expectedVersion, Instant observedAt, PspOperation newOperation) {
        Authorization current = authorizationRepository.findForUpdateByMerchantIdAndId(authorization.merchantId(), authorization.id())
                .orElseThrow(() -> new IllegalStateException("Authorization not found"));
        validateUpdate(current, authorization, expectedVersion, observedAt, newOperation);
        if (newOperation != null) {
            requireTimestamp(newOperation.createdAt());
        }
        authorizationRepository.update(current, authorization, expectedVersion);
        if (newOperation != null) {
            pspOperationRepository.insert(newOperation);
        }
    }

    private static void validateUpdate(Authorization current, Authorization replacement, long expectedVersion,
            Instant observedAt, PspOperation newOperation) {
        if (current.version() != expectedVersion || replacement.version() <= expectedVersion) {
            throw new IllegalStateException("Authorization version conflict");
        }
        boolean newCapture = current.capture() == null && replacement.capture() != null;
        boolean newVoid = current.authorizationVoid() == null && replacement.authorizationVoid() != null;
        if ((newCapture && newVoid) || (newOperation != null) != (newCapture || newVoid)) {
            throw new IllegalStateException("Operation history and authorization change conflict");
        }
        Authorization expected;
        if (newCapture) {
            Capture capture = replacement.capture();
            PspOperation operation = Objects.requireNonNull(newOperation);
            requireOperation(operation, current.merchantId(), PspOperationType.CAPTURE,
                    capture.id().value(), observedAt);
            expected = current.beginCapture(capture.id(), capture.amount(), capture.decision(), observedAt);
        } else if (newVoid) {
            PspOperation operation = Objects.requireNonNull(newOperation);
            requireOperation(operation, current.merchantId(), PspOperationType.VOID,
                    current.id().value(), observedAt);
            expected = current.beginVoid(replacement.authorizationVoid().decision(), observedAt);
        } else {
            expected = current.resolve(observedAt);
        }
        if (!expected.equals(replacement)) {
            throw new IllegalStateException("Authorization replacement is not a valid domain transition");
        }
    }

    private static void requireOperation(PspOperation operation, String merchantId,
            PspOperationType operationType, UUID resultId, Instant acceptedAt) {
        PspOperation expected = new PspOperation(merchantId, operationType, operation.keyHash(),
                operation.inputHash(), resultId, acceptedAt);
        if (!expected.equals(operation)) {
            throw new IllegalArgumentException("PSP operation does not match its authorization");
        }
    }

    private static void requireTimestamp(Instant instant) {
        if (instant.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("PSP timestamp is not representable in PostgreSQL");
        }
    }
}
