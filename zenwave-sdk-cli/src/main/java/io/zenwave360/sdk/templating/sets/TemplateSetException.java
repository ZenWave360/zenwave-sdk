package io.zenwave360.sdk.templating.sets;

import java.util.List;

/**
 * Template set load/validation failure carrying every collected error.
 * Each error is already formatted as {@code template set '<name>' (<source>): <field>: <problem>}.
 */
public class TemplateSetException extends RuntimeException {

    private final List<String> errors;

    public TemplateSetException(List<String> errors) {
        super(String.join("\n", errors));
        this.errors = List.copyOf(errors);
    }

    public TemplateSetException(String error) {
        this(List.of(error));
    }

    public List<String> getErrors() {
        return errors;
    }
}
