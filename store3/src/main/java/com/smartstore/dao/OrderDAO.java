package com.smartstore.dao;

import com.smartstore.model.Order;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.sql.Timestamp;
import java.util.List;

@Repository
public class OrderDAO {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** Inserts the order as PENDING (stock reserved, payment not yet settled) and returns its id. */
    public int insertPending(Order order) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO orders(customer_id, product_id, quantity, total, date, status, payment_method) " +
                    "VALUES (?,?,?,?,?,'PENDING',?)", Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, order.getCustomerId());
            ps.setInt(2, order.getProductId());
            ps.setInt(3, order.getQuantity());
            ps.setDouble(4, order.getTotal());
            ps.setTimestamp(5, Timestamp.valueOf(order.getDate()));
            ps.setString(6, order.getPaymentMethod());
            return ps;
        }, keys);
        return keys.getKey().intValue();
    }

    /** PENDING -> COMPLETED. Returns false if the order is no longer pending (e.g. it timed out). */
    public boolean markCompleted(int orderId, String paymentReference) {
        return jdbcTemplate.update(
                "UPDATE orders SET status='COMPLETED', payment_reference=? WHERE id=? AND status='PENDING'",
                paymentReference, orderId) == 1;
    }

    /** PENDING -> CANCELLED. Returns false if it was not pending, so stock is returned exactly once. */
    public boolean markCancelled(int orderId) {
        return jdbcTemplate.update("UPDATE orders SET status='CANCELLED' WHERE id=? AND status='PENDING'", orderId) == 1;
    }

    public record PendingOrder(int id, int productId, int quantity) {}

    public List<PendingOrder> findPendingOlderThan(LocalDateTime cutoff) {
        return jdbcTemplate.query(
                "SELECT id, product_id, quantity FROM orders WHERE status='PENDING' AND date < ? ORDER BY id",
                (rs, i) -> new PendingOrder(rs.getInt("id"), rs.getInt("product_id"), rs.getInt("quantity")),
                Timestamp.valueOf(cutoff));
    }

    public List<Order> findAll() {
        String sql = "SELECT * FROM orders ORDER BY date DESC";
        return jdbcTemplate.query(sql, new BeanPropertyRowMapper<>(Order.class));
    }

    public List<Order> findByCustomer(Integer customerId) {
        String sql = "SELECT * FROM orders WHERE customer_id=? ORDER BY date DESC";
        return jdbcTemplate.query(sql, new BeanPropertyRowMapper<>(Order.class), customerId);
    }

    public Double todaySales() {
        String sql = "SELECT COALESCE(SUM(total),0) FROM orders WHERE status='COMPLETED' AND DATE(date) = CURDATE()";
        return jdbcTemplate.queryForObject(sql, Double.class);
    }

    public Integer countAll() {
        String sql = "SELECT COUNT(*) FROM orders WHERE status='COMPLETED'";
        return jdbcTemplate.queryForObject(sql, Integer.class);
    }
}
