package it.lap.roomflow.catalog.error;

/** A business rule rejects the request: 409 with a stable {@code code} (docs/api.md#error-body). */
public class BusinessRuleException extends RuntimeException {

    private final String code;

    public BusinessRuleException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
