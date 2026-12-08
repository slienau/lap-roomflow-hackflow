package it.lap.roomflow.catalog.error;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * A business rule rejects the request: 409 (docs/api.md#status-codes). Rules listed in docs/api.md#error-body
 * carry their stable {@code code}; other 409s have none, because a new code is a contract change.
 */
public class BusinessRuleException extends RuntimeException {

    private final @Nullable String code;

    public BusinessRuleException(String code, String message) {
        super(message);
        this.code = code;
    }

    public BusinessRuleException(String message) {
        super(message);
        this.code = null;
    }

    public Optional<String> getCode() {
        return Optional.ofNullable(code);
    }
}
