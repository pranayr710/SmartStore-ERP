package com.smartstore.payment;

/** Outcome of a charge. {@code reference} identifies an approved charge, e.g. for a refund. */
public record PaymentResult(boolean approved, String reference, String declineReason) {

    public static PaymentResult approved(String reference) {
        return new PaymentResult(true, reference, null);
    }

    public static PaymentResult declined(String reason) {
        return new PaymentResult(false, null, reason);
    }
}
