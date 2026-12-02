package com.smartstore.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Periodically cancels orders stuck in PENDING (see OrderService#expirePendingOlderThan). */
@Component
public class PendingOrderExpiry {

    private static final Logger log = LoggerFactory.getLogger(PendingOrderExpiry.class);

    private final OrderService orders;
    private final Duration timeout;

    public PendingOrderExpiry(OrderService orders, @Value("${orders.pending-timeout:PT10M}") Duration timeout) {
        this.orders = orders;
        this.timeout = timeout;
    }

    @Scheduled(fixedDelayString = "${orders.pending-sweep-interval:PT1M}")
    public void sweep() {
        int cancelled = orders.expirePendingOlderThan(timeout);
        if (cancelled > 0) {
            log.warn("Cancelled {} order(s) pending for more than {}; their stock was returned", cancelled, timeout);
        }
    }
}
