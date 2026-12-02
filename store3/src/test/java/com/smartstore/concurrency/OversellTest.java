package com.smartstore.concurrency;

import com.smartstore.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 100 customers try to buy the last 10 units at the same instant.
 * Exactly 10 orders may succeed, stock must end at 0, and the orders table
 * must agree with the stock column.
 */
@SpringBootTest
@ActiveProfiles("it")
class OversellTest {

    private static final int STOCK = 10;
    private static final int BUYERS = 100;

    @Autowired OrderService orders;
    @Autowired JdbcTemplate jdbc;

    private int productId;

    @BeforeEach
    void seedProduct() {
        jdbc.update("INSERT INTO products (name, category, brand, price, stock) VALUES (?, 'Test', 'Test', 100, ?)",
                "oversell-" + System.nanoTime(), STOCK);
        productId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Integer.class);
    }

    @Test
    void hundredBuyersTenUnitsNeverOversells() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(BUYERS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Map<String, Object>>> results = new ArrayList<>();
        for (int i = 0; i < BUYERS; i++) {
            int customer = 1000 + i;
            results.add(pool.submit(() -> {
                start.await();
                return orders.placeOrder(customer, productId, 1);
            }));
        }
        start.countDown();

        int accepted = 0;
        for (Future<Map<String, Object>> f : results) {
            if ("OK".equals(f.get().get("status"))) accepted++;
        }
        pool.shutdown();

        int stock = jdbc.queryForObject("SELECT stock FROM products WHERE id = ?", Integer.class, productId);
        int orderRows = jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE product_id = ?", Integer.class, productId);
        System.out.printf("[oversell] accepted=%d orderRows=%d finalStock=%d (stock was %d)%n",
                accepted, orderRows, stock, STOCK);

        assertEquals(STOCK, accepted, "orders accepted");
        assertEquals(STOCK, orderRows, "order rows written");
        assertEquals(0, stock, "final stock");
    }
}
