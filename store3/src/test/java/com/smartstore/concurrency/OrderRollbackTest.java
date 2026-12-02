package com.smartstore.concurrency;

import com.smartstore.dao.OrderDAO;
import com.smartstore.service.OrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

/** If the order row cannot be written, the stock reservation must not survive (phase 1 rolls back). */
@SpringBootTest
@ActiveProfiles("it")
class OrderRollbackTest {

    @Autowired OrderService orders;
    @Autowired JdbcTemplate jdbc;
    @SpyBean OrderDAO orderDAO;

    @Test
    void failedOrderInsertRestoresStock() {
        jdbc.update("INSERT INTO products (name, category, brand, price, stock) VALUES (?, 'Test', 'Test', 100, 5)",
                "rollback-" + System.nanoTime());
        int productId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Integer.class);

        doThrow(new DataIntegrityViolationException("simulated failure")).when(orderDAO).insertPending(any());

        assertThrows(DataIntegrityViolationException.class, () -> orders.placeOrder(1, productId, 2));
        assertEquals(5, jdbc.queryForObject("SELECT stock FROM products WHERE id = ?", Integer.class, productId));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE product_id = ?", Integer.class, productId));
    }
}
