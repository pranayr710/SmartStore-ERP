package com.smartstore.inventory;

import java.util.function.Supplier;

/**
 * One way of taking units out of stock without overselling.
 *
 * {@link #reserve} runs inside the order transaction, so a reservation commits or
 * rolls back together with its order row. {@link #guard} wraps the whole
 * transaction, for strategies that need a lock held until commit.
 */
public interface InventoryReservation {

    /** Name used in configuration ({@code inventory.strategy}) and in benchmark output. */
    String name();

    /** @return true if {@code quantity} units were taken out of stock, false if not enough remain. */
    boolean reserve(int productId, int quantity);

    /** Runs the order transaction. The default adds nothing. */
    default <T> T guard(Supplier<T> orderTransaction) {
        return orderTransaction.get();
    }
}
