package com.smartstore.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Simulated; ported from pranayr710/E-Commerce-System (ecommerce.payment.CreditCardProcessor). */
@Component
public class CreditCardProcessor extends SimulatedProcessor {

    public CreditCardProcessor(@Value("${payments.simulated.credit-card-limit:500000}") double limit) {
        super(limit, "CC");
    }

    @Override
    public PaymentMethod method() {
        return PaymentMethod.CREDIT_CARD;
    }
}
