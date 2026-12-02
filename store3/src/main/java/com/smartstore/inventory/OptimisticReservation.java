package com.smartstore.inventory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Read stock and version without locking, then write only if the version is
 * unchanged; if another buyer got there first, read again and retry.
 *
 * This needs READ COMMITTED: under MySQL's default REPEATABLE READ the re-read
 * returns the transaction's original snapshot, so the version never appears to
 * change and every retry fails. The order transaction sets READ COMMITTED.
 */
@Component
public class OptimisticReservation implements InventoryReservation {

    private final JdbcTemplate jdbc;
    private final int maxAttempts;
    private final AtomicLong retries = new AtomicLong();
    private final AtomicLong exhausted = new AtomicLong();

    public OptimisticReservation(JdbcTemplate jdbc,
                                 @Value("${inventory.optimistic.max-attempts:100}") int maxAttempts) {
        this.jdbc = jdbc;
        this.maxAttempts = maxAttempts;
    }

    @Override
    public String name() {
        return "optimistic";
    }

    @Override
    public boolean reserve(int productId, int quantity) {
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT stock, version FROM products WHERE id = ?", productId);
            if (rows.isEmpty()) {
                return false;
            }
            int stock = ((Number) rows.get(0).get("stock")).intValue();
            int version = ((Number) rows.get(0).get("version")).intValue();
            if (stock < quantity) {
                return false;
            }
            int updated = jdbc.update(
                    "UPDATE products SET stock = ?, version = version + 1 WHERE id = ? AND version = ?",
                    stock - quantity, productId, version);
            if (updated == 1) {
                return true;
            }
            retries.incrementAndGet();
            backoff(attempt);
        }
        exhausted.incrementAndGet();
        throw new ReservationConflictException(
                "Stock for product " + productId + " kept changing; gave up after " + maxAttempts + " attempts");
    }

    public long retries() {
        return retries.get();
    }

    public long exhausted() {
        return exhausted.get();
    }

    public void resetCounters() {
        retries.set(0);
        exhausted.set(0);
    }

    private static void backoff(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(0, Math.min(10, attempt) + 1));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
