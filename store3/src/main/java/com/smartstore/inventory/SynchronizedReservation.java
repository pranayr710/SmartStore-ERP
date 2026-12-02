package com.smartstore.inventory;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.function.Supplier;

/**
 * A plain read-check-write made safe with a JVM lock held across the whole order
 * transaction, so the next buyer reads stock only after the previous order has
 * committed. (Holding the lock only around the reserve call is not enough: the
 * next thread could read stock before the previous transaction commits.)
 *
 * Correct with one application instance, and wrong with two: the lock lives in
 * one JVM's memory and the database knows nothing about it. It is here as the
 * baseline that the multi-instance benchmark is meant to break.
 */
@Component
public class SynchronizedReservation implements InventoryReservation {

    private final JdbcTemplate jdbc;
    private final Object lock = new Object();

    public SynchronizedReservation(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String name() {
        return "synchronized";
    }

    @Override
    public boolean reserve(int productId, int quantity) {
        List<Integer> rows = jdbc.queryForList("SELECT stock FROM products WHERE id = ?", Integer.class, productId);
        if (rows.isEmpty() || rows.get(0) == null || rows.get(0) < quantity) {
            return false;
        }
        jdbc.update("UPDATE products SET stock = ? WHERE id = ?", rows.get(0) - quantity, productId);
        return true;
    }

    @Override
    public <T> T guard(Supplier<T> orderTransaction) {
        synchronized (lock) {
            return orderTransaction.get();
        }
    }
}
