package io.zenwave360.example.payments.core.inbound.errors;

/**
 * Error VoidFailed of the service methods, carrying its <code>VoidFailed</code> output.
 */
public class VoidFailedException extends RuntimeException {

    private final io.zenwave360.example.payments.core.inbound.dtos.VoidFailed error;

    public VoidFailedException(io.zenwave360.example.payments.core.inbound.dtos.VoidFailed error) {
        this(error, "VoidFailed");
    }

    /** {@code message}: the Problem Details {@code detail} in the HTTP response. */
    public VoidFailedException(io.zenwave360.example.payments.core.inbound.dtos.VoidFailed error, String message) {
        super(message);
        this.error = error;
    }

    public io.zenwave360.example.payments.core.inbound.dtos.VoidFailed getError() {
        return error;
    }
}
