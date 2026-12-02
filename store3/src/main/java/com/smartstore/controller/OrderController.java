package com.smartstore.controller;

import com.smartstore.model.Order;
import com.smartstore.security.SessionUser;
import com.smartstore.service.IdempotencyConflictException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import com.smartstore.service.OrderService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    @Autowired
    private OrderService orderService;

    /**
     * Optional {@code Idempotency-Key} header: a retry with the same key and body gets
     * the original response and places no second order; the same key with a different
     * body gets 422.
     */
    @PostMapping
    public Map<String, Object> create(@RequestBody Order body,
                                      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                      @AuthenticationPrincipal SessionUser user) {
        if (idempotencyKey != null && (idempotencyKey.isBlank() || idempotencyKey.length() > 100)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key must be 1-100 characters");
        }
        // The buyer is whoever is signed in; a customerId in the body is ignored.
        // Keys are scoped per user, so two customers cannot collide on the same key.
        String scopedKey = idempotencyKey == null ? null : user.id() + ":" + idempotencyKey;
        return orderService.placeOrderIdempotent(scopedKey, user.id(), body.getProductId(), body.getQuantity());
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<Map<String, Object>> idempotencyConflict(IdempotencyConflictException e) {
        return ResponseEntity.unprocessableEntity().body(Map.of("status", "ERROR", "message", e.getMessage()));
    }

    @GetMapping
    public List<Order> all() {
        return orderService.getAllOrders();
    }

    @GetMapping("/customer/{customerId}")
    public List<Order> byCustomer(@PathVariable Integer customerId, @AuthenticationPrincipal SessionUser user) {
        if (user.isCustomer() && user.id() != customerId) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Customers can only see their own orders");
        }
        return orderService.getOrdersForCustomer(customerId);
    }

    @GetMapping("/today-sales")
    public Double todaySales() {
        return orderService.todaySales();
    }
}
