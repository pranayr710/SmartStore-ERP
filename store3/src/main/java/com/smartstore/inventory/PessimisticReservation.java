package com.smartstore.inventory;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Lock the product row with SELECT ... FOR UPDATE, then check and write.
 * The lock is held until the order transaction commits, so concurrent buyers of
 * the same product queue behind each other. Correct across instances; the cost
 * is that a hot product becomes a queue.
 */
@Component
public class PessimisticReservation implements InventoryReservation {

    private final JdbcTemplate jdbc;

    public PessimisticReservation(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String name() {
        return "pessimistic";
    }

    @Override
    public boolean reserve(int productId, int quantity) {
        List<Integer> rows = jdbc.queryForList("SELECT stock FROM products WHERE id = ? FOR UPDATE",
                Integer.class, productId);
        if (rows.isEmpty() || rows.get(0) == null || rows.get(0) < quantity) {
            return false;
        }
        jdbc.update("UPDATE products SET stock = ? WHERE id = ?", rows.get(0) - quantity, productId);
        return true;
    }
}
