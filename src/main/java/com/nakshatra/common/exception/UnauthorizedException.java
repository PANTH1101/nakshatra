package com.nakshatra.common.exception;

/**
 * Signals an authentication failure mapped to HTTP 401 Unauthorized.
 */
public class UnauthorizedException extends RuntimeException {
    public UnauthorizedException(String message) {
        super(message);
    }
}
