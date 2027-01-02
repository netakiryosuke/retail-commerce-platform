package com.netakiryosuke.mockpsp.application.service;

import com.netakiryosuke.mockpsp.application.exception.MockVerificationNotFoundException;
import com.netakiryosuke.mockpsp.application.exception.PaymentCustomerNotFoundException;
import com.netakiryosuke.mockpsp.application.exception.PaymentMethodNotFoundException;
import com.netakiryosuke.mockpsp.configuration.PspAuthentication;
import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.entity.PaymentCustomer;
import com.netakiryosuke.mockpsp.domain.entity.PaymentMethod;
import com.netakiryosuke.mockpsp.domain.repository.MockVerificationRepository;
import com.netakiryosuke.mockpsp.domain.repository.PaymentCustomerRepository;
import com.netakiryosuke.mockpsp.domain.valueobject.MerchantCustomerReference;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentCustomerApplicationService {
    private final PaymentCustomerRepository paymentCustomerRepository;
    private final MockVerificationRepository mockVerificationRepository;

    public PaymentCustomerApplicationService(PaymentCustomerRepository paymentCustomerRepository,
            MockVerificationRepository mockVerificationRepository) {
        this.paymentCustomerRepository = paymentCustomerRepository;
        this.mockVerificationRepository = mockVerificationRepository;
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.customer.read')""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<PaymentCustomer> search(MerchantCustomerReference merchantCustomerReference) {
        String merchantId = currentMerchantId();
        Optional<PaymentCustomer> observed = paymentCustomerRepository.findByMerchantIdAndMerchantCustomerReference(
                merchantId, merchantCustomerReference);
        if (observed.isEmpty()) {
            return List.of();
        }
        PaymentCustomer customer = observed.orElseThrow();
        if (!Objects.equals(merchantId, customer.merchantId())
                || !merchantCustomerReference.equals(customer.merchantCustomerReference())) {
            throw new IllegalStateException("Stored payment customer scope mismatch");
        }
        return List.of(customer);
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.customer.read')""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PaymentCustomer lookup(PaymentCustomerId paymentCustomerId) {
        return findPaymentCustomer(paymentCustomerId).orElseThrow(PaymentCustomerNotFoundException::new);
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.method.read')""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<PaymentMethod> searchMethods(PaymentCustomerId paymentCustomerId, Pageable pageable) {
        if (pageable == null || pageable.isUnpaged() || pageable.getSort().isSorted()
                || pageable.getPageSize() < 1 || pageable.getPageSize() > 100) {
            throw new IllegalArgumentException("Payment method search requires page size 1 to 100 without custom sort");
        }
        PaymentCustomer customer = findPaymentCustomer(paymentCustomerId)
                .orElseThrow(PaymentCustomerNotFoundException::new);
        List<PaymentMethod> methods = customer.paymentMethods().stream()
                .sorted(Comparator.comparing(method -> method.id().value().toString()))
                .skip(pageable.getOffset())
                .limit(pageable.getPageSize())
                .toList();
        return new PageImpl<>(methods, pageable, customer.paymentMethods().size());
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.method.read')""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PaymentMethod lookupMethod(PaymentCustomerId paymentCustomerId, PaymentMethodId paymentMethodId) {
        return findPaymentCustomer(paymentCustomerId)
                .flatMap(customer -> customer.findPaymentMethod(paymentMethodId))
                .orElseThrow(PaymentMethodNotFoundException::new);
    }

    @PreAuthorize("""
            isAuthenticated() and authentication instanceof T(com.netakiryosuke.mockpsp.configuration.PspAuthentication) \
            and hasAuthority('SCOPE_psp.method.verify')""")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MockVerification lookupVerification(VerificationId mockVerificationId) {
        MockVerification verification = mockVerificationRepository.findByMerchantIdAndId(currentMerchantId(), mockVerificationId)
                .orElseThrow(MockVerificationNotFoundException::new);
        if (!mockVerificationId.equals(verification.id())) {
            throw new IllegalStateException("Stored verification scope mismatch");
        }
        return verification;
    }

    private Optional<PaymentCustomer> findPaymentCustomer(PaymentCustomerId paymentCustomerId) {
        String merchantId = currentMerchantId();
        return paymentCustomerRepository.findByMerchantIdAndId(merchantId, paymentCustomerId).map(customer -> {
            if (!Objects.equals(merchantId, customer.merchantId()) || !paymentCustomerId.equals(customer.id())) {
                throw new IllegalStateException("Stored payment customer scope mismatch");
            }
            return customer;
        });
    }

    private static String currentMerchantId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof PspAuthentication psp) || !psp.isAuthenticated()) {
            throw new AccessDeniedException("PSP authentication is required");
        }
        return psp.getPrincipal();
    }
}
