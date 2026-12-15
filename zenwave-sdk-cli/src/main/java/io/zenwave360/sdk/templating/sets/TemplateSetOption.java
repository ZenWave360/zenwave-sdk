package io.zenwave360.sdk.templating.sets;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Option declared in a template set manifest.
 */
public class TemplateSetOption {

    public enum Type {
        string, bool, number, enumeration;

        static Type parse(String value) {
            return switch (value) {
                case "string" -> string;
                case "boolean" -> bool;
                case "number" -> number;
                case "enum" -> enumeration;
                default -> null;
            };
        }
    }

    private final String name;
    private final Type type;
    private final Object defaultValue;
    private final boolean required;
    private final String description;
    private final List<String> values;

    public TemplateSetOption(String name, Type type, Object defaultValue, boolean required, String description, List<String> values) {
        this.name = name;
        this.type = type;
        this.defaultValue = defaultValue;
        this.required = required;
        this.description = description;
        this.values = values == null ? List.of() : List.copyOf(values);
    }

    public String getName() {
        return name;
    }

    public Type getType() {
        return type;
    }

    public Object getDefaultValue() {
        return defaultValue;
    }

    public boolean isRequired() {
        return required;
    }

    public String getDescription() {
        return description;
    }

    public List<String> getValues() {
        return values;
    }

    /**
     * Coerces a raw value (e.g. a CLI string) to this option's type.
     * @throws IllegalArgumentException with the problem description
     */
    public Object coerce(Object raw) {
        if (raw == null) {
            return null;
        }
        switch (type) {
            case string:
                return raw.toString();
            case bool: {
                if (raw instanceof Boolean) {
                    return raw;
                }
                String s = raw.toString().trim();
                if (s.equalsIgnoreCase("true")) {
                    return Boolean.TRUE;
                }
                if (s.equalsIgnoreCase("false")) {
                    return Boolean.FALSE;
                }
                throw new IllegalArgumentException("'" + raw + "' is not a boolean");
            }
            case number: {
                if (raw instanceof Number) {
                    return raw;
                }
                String s = raw.toString().trim();
                try {
                    return Long.valueOf(s);
                } catch (NumberFormatException e) {
                    try {
                        return Double.valueOf(s);
                    } catch (NumberFormatException e2) {
                        throw new IllegalArgumentException("'" + raw + "' is not a number");
                    }
                }
            }
            case enumeration: {
                String s = raw.toString();
                if (!values.contains(s)) {
                    throw new IllegalArgumentException("'" + s + "' is not one of " + values);
                }
                return s;
            }
            default:
                return raw;
        }
    }

    /**
     * Applies defaults, coercion and required checks to user supplied values.
     * Errors are appended to {@code errors} as {@code "<prefix>options.<name>: <problem>"}.
     * Only declared options are returned; undeclared user values are ignored here.
     */
    public static Map<String, Object> resolveValues(Map<String, TemplateSetOption> declared, Map<String, ?> userValues, String errorPrefix, List<String> errors) {
        return resolveValues(declared, userValues, errorPrefix, errors, true);
    }

    /** As {@link #resolveValues(Map, Map, String, List)}; {@code checkRequired=false} skips the required check (nothing is rendered). */
    static Map<String, Object> resolveValues(Map<String, TemplateSetOption> declared, Map<String, ?> userValues, String errorPrefix, List<String> errors,
            boolean checkRequired) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (TemplateSetOption option : declared.values()) {
            Object raw = userValues == null ? null : userValues.get(option.name);
            Object value = null;
            if (raw != null) {
                try {
                    value = option.coerce(raw);
                } catch (IllegalArgumentException e) {
                    errors.add(errorPrefix + "options." + option.name + ": " + e.getMessage());
                    continue;
                }
            } else if (option.defaultValue != null) {
                value = option.defaultValue;
            } else if (option.required && checkRequired) {
                errors.add(errorPrefix + "options." + option.name + ": required option has no value");
                continue;
            }
            if (value != null) {
                result.put(option.name, value);
            }
        }
        return result;
    }
}
