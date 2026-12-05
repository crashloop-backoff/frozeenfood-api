package com.lezzat.b2b2c.frozenfood.exception;

/** Transisi status perjalanan (trip) atau penyelesaian stop tidak diizinkan. HTTP 409 Conflict. */
public class InvalidTripTransitionException extends RuntimeException {
    public InvalidTripTransitionException(String message) {
        super(message);
    }
}
