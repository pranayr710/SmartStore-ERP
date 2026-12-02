package com.smartstore.inventory;

/** An optimistic reservation lost the race too many times in a row. */
public class ReservationConflictException extends RuntimeException {
    public ReservationConflictException(String message) {
        super(message);
    }
}
