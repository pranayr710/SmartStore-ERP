package com.smartstore.concurrency;

import com.smartstore.security.SessionUser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Regression test, through the HTTP layer, for a deadlock found by the benchmark: with
 * open-session-in-view on, each request kept its connection between the reserve and
 * confirm transactions, so with the synchronized strategy and more concurrent requests
 * than pool connections, connection holders waited on the lock while the lock holder
 * waited for a connection. With a 3-connection pool this hung until Hikari's 30 s timeout.
 */
@SpringBootTest(properties = {
        "inventory.strategy=synchronized",
        "spring.datasource.hikari.maximum-pool-size=3",
        "spring.datasource.hikari.connection-timeout=5000"})
@AutoConfigureMockMvc
@ActiveProfiles("it")
class OrderPoolExhaustionTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @Test
    void moreConcurrentOrdersThanConnectionsDoNotDeadlock() {
        jdbc.update("INSERT INTO products (name, category, brand, price, stock) VALUES (?, 'Test', 'Test', 100, 10)",
                "pool-" + System.nanoTime());
        int productId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Integer.class);
        var customer = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new SessionUser(5, "c5", "CUSTOMER"), null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));

        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            ExecutorService pool = Executors.newFixedThreadPool(20);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return mvc.perform(post("/api/orders").with(customer).with(csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"productId\":" + productId + ",\"quantity\":1}"))
                            .andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> f : results) {
                assertEquals(200, f.get());
            }
            pool.shutdown();
        });
        assertEquals(10, jdbc.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE product_id = ? AND status = 'COMPLETED'", Integer.class, productId));
    }
}
