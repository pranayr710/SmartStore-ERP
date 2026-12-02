package com.smartstore.concurrency;

import com.smartstore.payment.CreditCardProcessor;
import com.smartstore.payment.PaymentMethod;
import com.smartstore.payment.PaymentResult;
import com.smartstore.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

/**
 * Reserve -> pay -> confirm or compensate. Stock must end up taken exactly when an
 * order is COMPLETED, and returned in every other outcome.
 */
@SpringBootTest(properties = "payments.simulated.credit-card-limit=1000")
@ActiveProfiles("it")
class PaymentFlowTest {

    @Autowired OrderService orders;
    @Autowired JdbcTemplate jdbc;
    @SpyBean CreditCardProcessor card;

    private int productId;

    @BeforeEach
    void seed() {
        jdbc.update("INSERT INTO products (name, category, brand, price, stock) VALUES (?, 'Test', 'Test', 100, 10)",
                "pay-" + System.nanoTime());
        productId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Integer.class);
    }

    private int stock() {
        return jdbc.queryForObject("SELECT stock FROM products WHERE id = ?", Integer.class, productId);
    }

    private String status(Object orderId) {
        return jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, orderId);
    }

    private String onlyOrderStatus() {
        return jdbc.queryForObject("SELECT status FROM orders WHERE product_id = ?", String.class, productId);
    }

    @Test
    void approvedPaymentCompletesTheOrder() {
        Map<String, Object> r = orders.placeOrderIdempotent(null, 1, productId, 3, PaymentMethod.CREDIT_CARD);

        assertEquals("OK", r.get("status"));
        assertEquals("COMPLETED", status(r.get("orderId")));
        assertNotNull(jdbc.queryForObject("SELECT payment_reference FROM orders WHERE id = ?", String.class, r.get("orderId")));
        assertEquals(7, stock());
    }

    @Test
    void declinedPaymentCancelsAndReturnsStock() {
        // 10 x 150 = 1500, over the 1000 card limit configured for this test.
        jdbc.update("UPDATE products SET price = 150 WHERE id = ?", productId);
        Map<String, Object> r = orders.placeOrderIdempotent(null, 1, productId, 10, PaymentMethod.CREDIT_CARD);

        assertEquals("ERROR", r.get("status"));
        assertTrue(r.get("message").toString().startsWith("Payment declined"), r.toString());
        assertEquals("CANCELLED", onlyOrderStatus());
        assertEquals(10, stock());
    }

    @Test
    void providerFailureCancelsAndReturnsStock() {
        doThrow(new RuntimeException("gateway timeout")).when(card).charge(anyInt(), anyDouble());

        Map<String, Object> r = orders.placeOrderIdempotent(null, 1, productId, 4, PaymentMethod.CREDIT_CARD);

        assertEquals("ERROR", r.get("status"));
        assertEquals("CANCELLED", onlyOrderStatus());
        assertEquals(10, stock());
    }

    @Test
    void otherPaymentMethodsAreRouted() {
        assertEquals("OK", orders.placeOrderIdempotent(null, 1, productId, 1, PaymentMethod.PAYPAL).get("status"));
        assertEquals("OK", orders.placeOrderIdempotent(null, 1, productId, 1, PaymentMethod.BANK_TRANSFER).get("status"));
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(DISTINCT payment_method) FROM orders WHERE product_id = ? AND status = 'COMPLETED'",
                Integer.class, productId));
    }

    @Test
    void ordersAbandonedMidPaymentAreExpiredAndTheirStockReturned() {
        // A process that crashed after phase 1: stock taken, order PENDING, never paid.
        jdbc.update("UPDATE products SET stock = stock - 2 WHERE id = ?", productId);
        jdbc.update("INSERT INTO orders (customer_id, product_id, quantity, total, date, status, payment_method) " +
                "VALUES (1, ?, 2, 200, NOW() - INTERVAL 1 HOUR, 'PENDING', 'CREDIT_CARD')", productId);

        int cancelled = orders.expirePendingOlderThan(Duration.ofMinutes(10));

        assertTrue(cancelled >= 1);
        assertEquals("CANCELLED", onlyOrderStatus());
        assertEquals(10, stock());
        assertEquals(0, orders.expirePendingOlderThan(Duration.ofMinutes(10)), "an order is expired only once");
    }

    @Test
    void paymentThatSettlesAfterExpiryIsRefunded() {
        // The sweeper cancels the order while the provider is still charging it.
        doAnswer(inv -> {
            // Payment hangs past the pending timeout, and the sweeper runs meanwhile.
            jdbc.update("UPDATE orders SET date = NOW() - INTERVAL 1 HOUR WHERE product_id = ? AND status = 'PENDING'", productId);
            assertEquals(1, orders.expirePendingOlderThan(Duration.ofMinutes(10)));
            return PaymentResult.approved("CC-late");
        }).when(card).charge(anyInt(), anyDouble());

        Map<String, Object> r = orders.placeOrderIdempotent(null, 1, productId, 3, PaymentMethod.CREDIT_CARD);

        assertEquals("ERROR", r.get("status"));
        assertTrue(r.get("message").toString().contains("refunded"), r.toString());
        verify(card).refund(eq("CC-late"), eq(300.0));
        assertEquals("CANCELLED", onlyOrderStatus());
        assertEquals(10, stock(), "stock returned exactly once");
    }

    @Test
    void duplicateWhilePaymentIsInFlightIsInProgressThenReplays() throws Exception {
        CountDownLatch charging = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(inv -> {
            charging.countDown();
            release.await(10, TimeUnit.SECONDS);
            return inv.callRealMethod();
        }).when(card).charge(anyInt(), anyDouble());

        String key = UUID.randomUUID().toString();
        CompletableFuture<Map<String, Object>> first =
                CompletableFuture.supplyAsync(() -> orders.placeOrderIdempotent(key, 1, productId, 1, PaymentMethod.CREDIT_CARD));
        assertTrue(charging.await(10, TimeUnit.SECONDS));

        assertEquals("IN_PROGRESS", orders.placeOrderIdempotent(key, 1, productId, 1, PaymentMethod.CREDIT_CARD).get("status"));

        release.countDown();
        Map<String, Object> done = first.get(10, TimeUnit.SECONDS);
        assertEquals("OK", done.get("status"));
        assertEquals(done, orders.placeOrderIdempotent(key, 1, productId, 1, PaymentMethod.CREDIT_CARD));
        assertEquals(9, stock());
    }

    @Test
    void reportsCountOnlyCompletedOrders() {
        jdbc.update("INSERT INTO orders (customer_id, product_id, quantity, total, date, status) " +
                "VALUES (1, ?, 1, 999999, NOW(), 'CANCELLED')", productId);
        Double todayIncludingCancelled = jdbc.queryForObject(
                "SELECT COALESCE(SUM(total),0) FROM orders WHERE DATE(date) = CURDATE()", Double.class);
        Double today = orders.todaySales();
        assertTrue(todayIncludingCancelled - today >= 999999, "the cancelled order is not counted as a sale");
    }
}
