package com.smartstore.controller;

import com.smartstore.model.Order;
import com.smartstore.service.IdempotencyConflictException;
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
@CrossOrigin(origins = "*")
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
                                      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        if (idempotencyKey != null && (idempotencyKey.isBlank() || idempotencyKey.length() > 100)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key must be 1-100 characters");
        }
        return orderService.placeOrderIdempotent(idempotencyKey, body.getCustomerId(), body.getProductId(), body.getQuantity());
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
    public List<Order> byCustomer(@PathVariable Integer customerId) {
        return orderService.getOrdersForCustomer(customerId);
    }

    @GetMapping("/today-sales")
    public Double todaySales() {
        return orderService.todaySales();
    }
}
