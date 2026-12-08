package com.capstone.platform.ai;

/** A model call failed: unreachable, timed out, refused, or returned nothing usable. */
public class LlmException extends RuntimeException {
    public LlmException(String message) {
        super(message);
    }

    public LlmException(String message, Throwable cause) {
        super(message, cause);
    }
}
