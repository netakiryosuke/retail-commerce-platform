package com.netakiryosuke.mockpsp.presentation;

import com.netakiryosuke.mockpsp.application.service.PaymentCustomerApplicationService;
import com.netakiryosuke.mockpsp.domain.entity.PaymentMethod;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodState;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class PaymentMethodRestController {
    private static final Pattern CANONICAL_UUID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private final PaymentCustomerApplicationService paymentCustomerApplicationService;

    public PaymentMethodRestController(PaymentCustomerApplicationService paymentCustomerApplicationService) {
        this.paymentCustomerApplicationService = paymentCustomerApplicationService;
    }

    @GetMapping(value = "/payment-customers/{customerid}/payment-methods/{methodid}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<PaymentMethodResponse> get(@PathVariable("customerid") String customerId,
            @PathVariable("methodid") String methodId) {
        PaymentMethod paymentMethod = paymentCustomerApplicationService.lookupMethod(
                new PaymentCustomerId(canonicalUuid(customerId)), new PaymentMethodId(canonicalUuid(methodId)));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new PaymentMethodResponse(
                paymentMethod.id().value(), paymentMethod.paymentCustomerId().value(), paymentMethod.state(),
                paymentMethod.brand(), paymentMethod.lastFour(), paymentMethod.createdAt()));
    }

    private static UUID canonicalUuid(String value) {
        if (!CANONICAL_UUID.matcher(value).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return UUID.fromString(value);
    }

    public record PaymentMethodResponse(UUID id, UUID customerId, PaymentMethodState state,
            String brand, String lastFour, Instant createdAt) {}
}
