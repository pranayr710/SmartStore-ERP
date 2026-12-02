package com.smartstore.payment;

import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Looks up the processor for a payment method. Replaces the switch statement in
 * E-Commerce-System's PaymentFactory: processors register themselves as Spring beans,
 * so adding a method means adding a class, not editing a switch.
 */
@Component
public class PaymentProcessors {

    private final Map<PaymentMethod, PaymentProcessor> byMethod = new EnumMap<>(PaymentMethod.class);

    public PaymentProcessors(List<PaymentProcessor> processors) {
        for (PaymentProcessor p : processors) {
            if (byMethod.put(p.method(), p) != null) {
                throw new IllegalStateException("Two processors registered for " + p.method());
            }
        }
    }

    public PaymentProcessor forMethod(PaymentMethod method) {
        PaymentProcessor p = byMethod.get(method);
        if (p == null) {
            throw new IllegalArgumentException("No processor for " + method);
        }
        return p;
    }
}
