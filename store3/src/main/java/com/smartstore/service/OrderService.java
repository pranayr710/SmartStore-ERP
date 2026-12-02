package com.smartstore.service;

import com.smartstore.dao.OrderDAO;
import com.smartstore.dao.ProductDAO;
import com.smartstore.inventory.InventoryReservation;
import com.smartstore.model.Order;
import com.smartstore.model.Product;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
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

    public OrderService(OrderDAO orderDAO,
                        ProductDAO productDAO,
                        List<InventoryReservation> strategies,
                        PlatformTransactionManager transactionManager,
                        @Value("${inventory.strategy:atomic}") String strategy) {
        this.orderDAO = orderDAO;
        this.productDAO = productDAO;
        this.strategies = strategies.stream()
                .collect(Collectors.toUnmodifiableMap(InventoryReservation::name, Function.identity()));
        this.defaultStrategy = strategy(strategy);

        // READ COMMITTED so that a retrying reader (the optimistic strategy) sees other
        // buyers' committed writes; under REPEATABLE READ it would re-read its own
        // stale snapshot forever. The other strategies do not depend on the level.
        this.orderTransaction = new TransactionTemplate(transactionManager);
        this.orderTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** Places an order using the configured {@code inventory.strategy} (default: atomic). */
    public Map<String, Object> placeOrder(Integer customerId, Integer productId, Integer quantity) {
        return placeOrder(defaultStrategy, customerId, productId, quantity);
    }

    /** Places an order with a named strategy. Used by the concurrency tests and the benchmark. */
    public Map<String, Object> placeOrder(String strategyName, Integer customerId, Integer productId, Integer quantity) {
        return placeOrder(strategy(strategyName), customerId, productId, quantity);
    }

    /**
     * The stock reservation and the order row commit or roll back together, in one
     * transaction, wrapped by whatever extra guard the strategy needs.
     */
    private Map<String, Object> placeOrder(InventoryReservation reservation,
                                           Integer customerId, Integer productId, Integer quantity) {
        if (customerId == null || productId == null || quantity == null || quantity <= 0) {
            return error("Invalid order details");
        }
        return reservation.guard(() -> orderTransaction.execute(tx -> {
            Product p = productDAO.findById(productId);
            if (p == null) {
                return error("Product not found");
            }
            if (!reservation.reserve(productId, quantity)) {
                return error("Only " + productDAO.currentStock(productId) + " items available in stock");
            }

            double price = p.getPrice() != null ? p.getPrice() : 0.0;
            Order order = new Order();
            order.setCustomerId(customerId);
            order.setProductId(productId);
            order.setQuantity(quantity);
            order.setTotal(price * quantity);
            order.setDate(LocalDateTime.now());
            orderDAO.insert(order);

            Map<String, Object> res = new HashMap<>();
            res.put("status", "OK");
            return res;
        }));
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
