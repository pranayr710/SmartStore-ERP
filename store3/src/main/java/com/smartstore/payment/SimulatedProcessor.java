package com.smartstore.payment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * A stand-in for a real payment provider: approves any amount up to a limit and
 * declines above it, so both outcomes can be exercised deterministically. There is no
 * real provider integration in this project.
 */
abstract class SimulatedProcessor implements PaymentProcessor {

    private static final Logger log = LoggerFactory.getLogger(SimulatedProcessor.class);

    private final double limit;
    private final String prefix;

    SimulatedProcessor(double limit, String prefix) {
        this.limit = limit;
        this.prefix = prefix;
    }

    @Override
    public PaymentResult charge(int orderId, double amount) {
        if (amount > limit) {
            return PaymentResult.declined(method() + " limit is " + limit);
        }
        String reference = prefix + "-" + UUID.randomUUID();
        log.debug("Simulated {} charge of {} for order {}: {}", method(), amount, orderId, reference);
        return PaymentResult.approved(reference);
    }

    @Override
    public void refund(String reference, double amount) {
        log.info("Simulated refund of {} for {}", amount, reference);
    }
}
