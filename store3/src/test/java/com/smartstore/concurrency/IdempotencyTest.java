package com.smartstore.concurrency;

import com.smartstore.security.SessionUser;
import com.smartstore.service.IdempotencyConflictException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import com.smartstore.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("it")
class IdempotencyTest {

    @Autowired OrderService orders;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    private int productId;

    @BeforeEach
    void seed() {
        jdbc.update("INSERT INTO products (name, category, brand, price, stock) VALUES (?, 'Test', 'Test', 100, 10)",
                "idem-" + System.nanoTime());
        productId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Integer.class);
    }

    private int stock() {
        return jdbc.queryForObject("SELECT stock FROM products WHERE id = ?", Integer.class, productId);
    }

    private int orderRows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE product_id = ?", Integer.class, productId);
    }

    @Test
    void retryWithSameKeyPlacesOneOrder() {
        String key = UUID.randomUUID().toString();
        Map<String, Object> first = orders.placeOrderIdempotent(key, 1, productId, 2);
        Map<String, Object> second = orders.placeOrderIdempotent(key, 1, productId, 2);

        assertEquals("OK", first.get("status"));
        assertEquals(first, second);
        assertEquals(1, orderRows());
        assertEquals(8, stock());
    }

    @Test
    void sameKeyDifferentRequestIsRejected() {
        String key = UUID.randomUUID().toString();
        orders.placeOrderIdempotent(key, 1, productId, 2);

        assertThrows(IdempotencyConflictException.class, () -> orders.placeOrderIdempotent(key, 1, productId, 3));
        assertEquals(1, orderRows());
        assertEquals(8, stock());
    }

    @Test
    void failedOutcomeIsReplayedNotRetried() {
        String key = UUID.randomUUID().toString();
        Map<String, Object> first = orders.placeOrderIdempotent(key, 1, productId, 50);   // more than in stock
        jdbc.update("UPDATE products SET stock = 100 WHERE id = ?", productId);          // restocked meanwhile
        Map<String, Object> second = orders.placeOrderIdempotent(key, 1, productId, 50);

        assertEquals("ERROR", first.get("status"));
        assertEquals(first, second);  // a retry with the same key reports the original outcome
        assertEquals(0, orderRows());
    }

    @Test
    void concurrentDuplicatesPlaceOneOrder() throws Exception {
        String key = UUID.randomUUID().toString();
        int clients = 20;
        ExecutorService pool = Executors.newFixedThreadPool(clients);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Map<String, Object>>> results = new ArrayList<>();
        for (int i = 0; i < clients; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return orders.placeOrderIdempotent(key, 1, productId, 1);
            }));
        }
        start.countDown();
        int ok = 0;
        var okResponses = new HashSet<Map<String, Object>>();
        for (Future<Map<String, Object>> f : results) {
            Map<String, Object> r = f.get();
            // A duplicate either replays the finished order or is told the first is still being paid.
            assertTrue(java.util.Set.of("OK", "IN_PROGRESS").contains(r.get("status")), r.toString());
            if ("OK".equals(r.get("status"))) {
                ok++;
                okResponses.add(r);
            }
        }
        pool.shutdown();

        assertTrue(ok >= 1);
        assertEquals(1, okResponses.size(), "every OK is the same order");
        assertEquals(1, orderRows());
        assertEquals(9, stock());
        assertEquals("OK", orders.placeOrderIdempotent(key, 1, productId, 1).get("status"), "replay after completion");
    }

    @Test
    void httpReuseWithDifferentBodyIs422() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = "{\"customerId\":1,\"productId\":" + productId + ",\"quantity\":%d}";
        var customer = authentication(new UsernamePasswordAuthenticationToken(
                new SessionUser(1, "c1", "CUSTOMER"), null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
        mvc.perform(post("/api/orders").with(customer).with(csrf()).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body.formatted(1)))
                .andExpect(status().isOk());
        mvc.perform(post("/api/orders").with(customer).with(csrf()).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body.formatted(2)))
                .andExpect(status().isUnprocessableEntity());
        assertEquals(1, orderRows());
    }
}
