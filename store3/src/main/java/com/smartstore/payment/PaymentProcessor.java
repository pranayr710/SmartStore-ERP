package com.smartstore.payment;

/**
 * One payment method. The interface comes from pranayr710/E-Commerce-System, extended
 * with a result (approved or declined, with a reference) and a refund, which an order
 * needs when it is cancelled after the money was taken.
 *
 * Implementations may be slow or fail: OrderService calls them outside any database
 * transaction, so a slow provider never holds a lock on the product row.
 */
public interface PaymentProcessor {

    PaymentMethod method();

    PaymentResult charge(int orderId, double amount);

    void refund(String reference, double amount);
}
