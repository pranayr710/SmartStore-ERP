package com.smartstore.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Simulated; ported from pranayr710/E-Commerce-System (ecommerce.payment.PayPalProcessor). */
@Component
public class PayPalProcessor extends SimulatedProcessor {

    public PayPalProcessor(@Value("${payments.simulated.paypal-limit:200000}") double limit) {
        super(limit, "PP");
    }

    @Override
    public PaymentMethod method() {
        return PaymentMethod.PAYPAL;
    }
}
