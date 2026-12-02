package com.smartstore.dao;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class IdempotencyDAO {

    public record StoredRequest(String requestHash, String response) {}

    private final JdbcTemplate jdbc;

    public IdempotencyDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Claims a key for this transaction. If another transaction holds the same key
     * uncommitted, InnoDB blocks here until it commits (then this returns false) or
     * rolls back (then this claim succeeds).
     *
     * @return true if the key was new, false if it already exists
     */
    public boolean claim(String key, String requestHash) {
        try {
            jdbc.update("INSERT INTO idempotency_keys (idem_key, request_hash) VALUES (?, ?)", key, requestHash);
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    public Optional<StoredRequest> find(String key) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT request_hash, response FROM idempotency_keys WHERE idem_key = ?", key);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        Object response = rows.get(0).get("response");
        return Optional.of(new StoredRequest((String) rows.get(0).get("request_hash"),
                response == null ? null : response.toString()));
    }

    public void attachOrder(String key, int orderId) {
        jdbc.update("UPDATE idempotency_keys SET order_id = ? WHERE idem_key = ?", orderId, key);
    }

    /** Final response for whichever key placed this order, if any (used when an order times out). */
    public void saveResponseForOrder(int orderId, String responseJson) {
        jdbc.update("UPDATE idempotency_keys SET response = ? WHERE order_id = ? AND response IS NULL", responseJson, orderId);
    }

    public void saveResponse(String key, String responseJson) {
        jdbc.update("UPDATE idempotency_keys SET response = ? WHERE idem_key = ?", responseJson, key);
    }
}
