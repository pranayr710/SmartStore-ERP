package com.smartstore.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartstore.dao.IdempotencyDAO;
import com.smartstore.dao.OrderDAO;
import com.smartstore.dao.ProductDAO;
import com.smartstore.inventory.InventoryReservation;
import com.smartstore.model.Order;
import com.smartstore.model.Product;
import com.smartstore.payment.PaymentMethod;
import com.smartstore.payment.PaymentProcessor;
import com.smartstore.payment.PaymentProcessors;
import com.smartstore.payment.PaymentResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class OrderService {

    private final OrderDAO orderDAO;
    private final ProductDAO productDAO;
    private final Map<String, InventoryReservation> strategies;
    private final InventoryReservation defaultStrategy;
    private final TransactionTemplate orderTransaction;
    private final IdempotencyDAO idempotency;
    private final ObjectMapper json;
    private final PaymentProcessors payments;

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    public OrderService(OrderDAO orderDAO,
                        ProductDAO productDAO,
                        IdempotencyDAO idempotency,
                        ObjectMapper json,
                        PaymentProcessors payments,
                        List<InventoryReservation> strategies,
                        PlatformTransactionManager transactionManager,
                        @Value("${inventory.strategy:atomic}") String strategy) {
        this.orderDAO = orderDAO;
        this.productDAO = productDAO;
        this.idempotency = idempotency;
        this.json = json;
        this.payments = payments;
        this.strategies = strategies.stream()
                .collect(Collectors.toUnmodifiableMap(InventoryReservation::name, Function.identity()));
        this.defaultStrategy = strategy(strategy);

        // READ COMMITTED so that a retrying reader (the optimistic strategy) sees other
        // buyers' committed writes; under REPEATABLE READ it would re-read its own
        // stale snapshot forever. The other strategies do not depend on the level.
        this.orderTransaction = new TransactionTemplate(transactionManager);
        this.orderTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** Places an order using the configured {@code inventory.strategy} (default: atomic), paid by card. */
    public Map<String, Object> placeOrder(Integer customerId, Integer productId, Integer quantity) {
        return placeOrder(defaultStrategy, null, customerId, productId, quantity, PaymentMethod.CREDIT_CARD);
    }

    /** As {@link #placeOrderIdempotent(String, Integer, Integer, Integer, PaymentMethod)}, paid by card. */
    public Map<String, Object> placeOrderIdempotent(String idempotencyKey,
                                                    Integer customerId, Integer productId, Integer quantity) {
        return placeOrderIdempotent(idempotencyKey, customerId, productId, quantity, PaymentMethod.CREDIT_CARD);
    }

    /**
     * Places an order at most once per {@code idempotencyKey}. Repeating a key with the
     * same request returns the first response without placing another order (or
     * {@code IN_PROGRESS} while the first is still being paid); reusing it for a
     * different request throws {@link IdempotencyConflictException}.
     * A null key places the order unconditionally.
     */
    public Map<String, Object> placeOrderIdempotent(String idempotencyKey, Integer customerId, Integer productId,
                                                    Integer quantity, PaymentMethod paymentMethod) {
        return placeOrder(defaultStrategy, idempotencyKey, customerId, productId, quantity, paymentMethod);
    }

    /** Places an order with a named strategy. Used by the concurrency tests and the benchmark. */
    public Map<String, Object> placeOrder(String strategyName, Integer customerId, Integer productId, Integer quantity) {
        return placeOrder(strategy(strategyName), null, customerId, productId, quantity, PaymentMethod.CREDIT_CARD);
    }

    /** What phase 1 hands to phases 2 and 3: either a finished result, or a reserved, pending order. */
    private record Reservation(Map<String, Object> finished, int orderId, double total) {
        static Reservation done(Map<String, Object> result) { return new Reservation(result, 0, 0); }
    }

    /**
     * Three phases, so a slow or failing payment provider never holds a database lock:
     *
     * 1. Transaction: claim the idempotency key, reserve stock, insert the order as PENDING.
     * 2. No transaction: charge the payment method.
     * 3. Transaction: mark the order COMPLETED, or CANCELLED with its stock returned.
     *
     * If the process dies between 1 and 3, the order stays PENDING with its stock held,
     * and {@link #expirePendingOlderThan} cancels it and returns the stock.
     */
    private Map<String, Object> placeOrder(InventoryReservation reservation, String idempotencyKey,
                                           Integer customerId, Integer productId, Integer quantity,
                                           PaymentMethod paymentMethod) {
        if (customerId == null || productId == null || quantity == null || quantity <= 0 || paymentMethod == null) {
            return error("Invalid order details");
        }

        // Phase 1
        Reservation r = reservation.guard(() -> orderTransaction.execute(tx -> {
            String requestHash = null;
            if (idempotencyKey != null) {
                requestHash = requestHash(customerId, productId, quantity, paymentMethod);
                if (!idempotency.claim(idempotencyKey, requestHash)) {
                    IdempotencyDAO.StoredRequest stored = idempotency.find(idempotencyKey)
                            .orElseThrow(() -> new IllegalStateException("claimed key vanished: " + idempotencyKey));
                    if (!stored.requestHash().equals(requestHash)) {
                        throw new IdempotencyConflictException(idempotencyKey);
                    }
                    return Reservation.done(stored.response() == null ? inProgress() : fromJson(stored.response()));
                }
            }
            Product p = productDAO.findById(productId);
            if (p == null) {
                return Reservation.done(finish(idempotencyKey, error("Product not found")));
            }
            if (!reservation.reserve(productId, quantity)) {
                return Reservation.done(finish(idempotencyKey,
                        error("Only " + productDAO.currentStock(productId) + " items available in stock")));
            }
            double total = (p.getPrice() != null ? p.getPrice() : 0.0) * quantity;
            Order order = new Order();
            order.setCustomerId(customerId);
            order.setProductId(productId);
            order.setQuantity(quantity);
            order.setTotal(total);
            order.setDate(LocalDateTime.now());
            order.setPaymentMethod(paymentMethod.name());
            int orderId = orderDAO.insertPending(order);
            if (idempotencyKey != null) {
                idempotency.attachOrder(idempotencyKey, orderId);
            }
            return new Reservation(null, orderId, total);
        }));
        if (r.finished() != null) {
            return r.finished();
        }

        // Phase 2: outside any transaction
        PaymentProcessor processor = payments.forMethod(paymentMethod);
        PaymentResult payment;
        try {
            payment = processor.charge(r.orderId(), r.total());
        } catch (RuntimeException e) {
            log.warn("Payment for order {} failed: {}", r.orderId(), e.toString());
            payment = PaymentResult.declined("Payment could not be processed");
        }

        // Phase 3
        PaymentResult result = payment;
        boolean refundNeeded = Boolean.TRUE.equals(reservation.guard(() -> orderTransaction.execute(tx ->
                result.approved() && !orderDAO.markCompleted(r.orderId(), result.reference()))));
        if (refundNeeded) {
            // Paid, but the order timed out and was cancelled (its stock already returned) meanwhile.
            processor.refund(result.reference(), r.total());
            return finishInOwnTransaction(idempotencyKey,
                    error("Order " + r.orderId() + " expired before payment completed; the payment was refunded"));
        }
        if (result.approved()) {
            Map<String, Object> ok = new HashMap<>();
            ok.put("status", "OK");
            ok.put("orderId", r.orderId());
            ok.put("paymentReference", result.reference());
            return finishInOwnTransaction(idempotencyKey, ok);
        }
        reservation.guard(() -> orderTransaction.execute(tx -> {
            if (orderDAO.markCancelled(r.orderId())) {
                productDAO.releaseStock(productId, quantity);
            }
            return null;
        }));
        return finishInOwnTransaction(idempotencyKey, error("Payment declined: " + result.declineReason()));
    }

    /**
     * Cancels orders that have been PENDING longer than {@code timeout} (the process died,
     * or payment never returned) and returns their stock. Safe to run concurrently with
     * live orders: an order is cancelled, and its stock returned, at most once.
     *
     * @return the number of orders cancelled
     */
    public int expirePendingOlderThan(Duration timeout) {
        int cancelled = 0;
        for (OrderDAO.PendingOrder o : orderDAO.findPendingOlderThan(LocalDateTime.now().minus(timeout))) {
            boolean done = Boolean.TRUE.equals(defaultStrategy.guard(() -> orderTransaction.execute(tx -> {
                if (!orderDAO.markCancelled(o.id())) {
                    return false;
                }
                productDAO.releaseStock(o.productId(), o.quantity());
                idempotency.saveResponseForOrder(o.id(), toJson(error("Order expired before payment completed")));
                return true;
            })));
            if (done) {
                cancelled++;
            }
        }
        return cancelled;
    }

    /** Records the final response for the key (inside the caller's transaction) and returns it. */
    private Map<String, Object> finish(String idempotencyKey, Map<String, Object> result) {
        if (idempotencyKey != null) {
            idempotency.saveResponse(idempotencyKey, toJson(result));
        }
        return result;
    }

    private Map<String, Object> finishInOwnTransaction(String idempotencyKey, Map<String, Object> result) {
        if (idempotencyKey == null) {
            return result;
        }
        return orderTransaction.execute(tx -> finish(idempotencyKey, result));
    }

    private static Map<String, Object> inProgress() {
        Map<String, Object> res = new HashMap<>();
        res.put("status", "IN_PROGRESS");
        res.put("message", "An order with this Idempotency-Key is still being processed; retry shortly");
        return res;
    }

    private static String requestHash(Integer customerId, Integer productId, Integer quantity, PaymentMethod method) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((customerId + "|" + productId + "|" + quantity + "|" + method).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String toJson(Map<String, Object> value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, Object> fromJson(String value) {
        try {
            return json.readValue(value, new TypeReference<Map<String, Object>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public InventoryReservation strategy(String name) {
        InventoryReservation s = strategies.get(name);
        if (s == null) {
            throw new IllegalArgumentException("Unknown inventory.strategy '" + name + "'; expected one of " + strategies.keySet());
        }
        return s;
    }

    private static Map<String, Object> error(String message) {
        Map<String, Object> res = new HashMap<>();
        res.put("status", "ERROR");
        res.put("message", message);
        return res;
    }

    public List<Order> getOrdersForCustomer(Integer customerId) {
        return orderDAO.findByCustomer(customerId);
    }

    public List<Order> getAllOrders() {
        return orderDAO.findAll();
    }

    public Double todaySales() {
        return orderDAO.todaySales();
    }

    public int totalOrders() {
        Integer c = orderDAO.countAll();
        return c == null ? 0 : c;
    }
}
