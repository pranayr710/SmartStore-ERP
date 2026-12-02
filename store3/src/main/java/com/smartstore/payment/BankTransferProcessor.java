package com.smartstore.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Simulated; ported from pranayr710/E-Commerce-System (ecommerce.payment.BankTransferProcessor). */
@Component
public class BankTransferProcessor extends SimulatedProcessor {

    public BankTransferProcessor(@Value("${payments.simulated.bank-transfer-limit:5000000}") double limit) {
        super(limit, "BT");
    }

    @Override
    public PaymentMethod method() {
        return PaymentMethod.BANK_TRANSFER;
    }
}
