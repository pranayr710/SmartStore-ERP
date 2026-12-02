package com.smartstore.inventory;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Check and decrement in one statement. The row lock taken by the UPDATE
 * serialises concurrent buyers inside the database, so it is correct across
 * any number of application instances, and no extra round trip is needed.
 */
@Component
public class AtomicReservation implements InventoryReservation {

    private final JdbcTemplate jdbc;

    public AtomicReservation(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String name() {
        return "atomic";
    }

    @Override
    public boolean reserve(int productId, int quantity) {
        return jdbc.update("UPDATE products SET stock = stock - ? WHERE id = ? AND stock >= ?",
                quantity, productId, quantity) == 1;
    }
}
