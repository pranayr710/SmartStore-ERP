package com.smartstore.service;

import com.smartstore.dao.OrderDAO;
import com.smartstore.dao.ProductDAO;
import com.smartstore.model.Order;
import com.smartstore.model.Product;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class OrderService {

    @Autowired
    private OrderDAO orderDAO;

    @Autowired
    private ProductDAO productDAO;

    /**
     * Places an order. Stock is reserved with a single conditional UPDATE, and the
     * reservation and the order row commit or roll back together.
     */
    @Transactional
    public Map<String, Object> placeOrder(Integer customerId, Integer productId, Integer quantity) {
        Map<String, Object> res = new HashMap<>();

        if (customerId == null || productId == null || quantity == null || quantity <= 0) {
            res.put("status", "ERROR");
            res.put("message", "Invalid order details");
            return res;
        }

        Product p = productDAO.findById(productId);
        if (p == null) {
            res.put("status", "ERROR");
            res.put("message", "Product not found");
            return res;
        }

        if (!productDAO.reserve(productId, quantity)) {
            res.put("status", "ERROR");
            res.put("message", "Only " + productDAO.currentStock(productId) + " items available in stock");
            return res;
        }

        double price = p.getPrice() != null ? p.getPrice() : 0.0;
        double total = price * quantity;

        Order order = new Order();
        order.setCustomerId(customerId);
        order.setProductId(productId);
        order.setQuantity(quantity);
        order.setTotal(total);
        order.setDate(LocalDateTime.now());

        orderDAO.insert(order);

        res.put("status", "OK");
        return res;
    }

    public List<Order> getOrdersForCustomer(Integer customerId) {
        return orderDAO.findByCustomer(customerId);
    }

    public List<Order> getAllOrders() {
        return orderDAO.findAll();
    }

    public Double todaySales() {
        return orderDAO.todaySales();
    }

    public int totalOrders() {
        Integer c = orderDAO.countAll();
        return c == null ? 0 : c;
    }
}
