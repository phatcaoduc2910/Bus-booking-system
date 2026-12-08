package com.example.busbooking.domain.exception;

public class InvalidIdempotencyKeyException extends BusinessException {
    public InvalidIdempotencyKeyException() {
        super("Idempotency-Key must be non-blank and at most 255 characters");
    }
}
