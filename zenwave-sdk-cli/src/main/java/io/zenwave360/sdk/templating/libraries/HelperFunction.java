package io.zenwave360.sdk.templating.libraries;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * A function of a {@link HelperLibrary}.
 *
 * @param name        function name (a JS identifier)
 * @param params      parameter names, in order; a trailing {@code ?} marks an optional parameter (optional ones last), a
 *                    trailing {@code ...} a varargs last parameter
 * @param returns     return type for docs: {@code String}, {@code boolean}, {@code number}, {@code List<...>}, {@code Map}, {@code Object}
 * @param description what it returns (docs)
 * @param body        implementation; receives the arguments as given (missing optional ones are null)
 */
public record HelperFunction(String name, List<String> params, String returns, String description, Body body) {

    @FunctionalInterface
    public interface Body {
        Object call(Args args);
    }

    public HelperFunction {
        params = List.copyOf(params);
    }

    public static HelperFunction of(String name, String params, String returns, String description, Body body) {
        List<String> list = params == null || params.isBlank() ? List.of() : List.of(params.trim().split("\\s*,\\s*"));
        return new HelperFunction(name, list, returns, description, body);
    }

    /** {@code name(a, b?, c...)}. */
    public String signature() {
        return name + "(" + String.join(", ", params) + ")";
    }

    int minArgs() {
        return (int) params.stream().filter(p -> !p.endsWith("?") && !p.endsWith("...")).count();
    }

    int maxArgs() {
        return params.stream().anyMatch(p -> p.endsWith("...")) ? Integer.MAX_VALUE : params.size();
    }

    /**
     * Calls the function, checking the number of arguments; trailing {@code null}s beyond the declared params are dropped.
     *
     * @throws IllegalArgumentException wrong number of arguments or argument types
     */
    public Object invoke(String libraryId, List<?> arguments) {
        return invoke(libraryId, arguments, name -> null);
    }

    /**
     * As {@link #invoke(String, List)}; {@code overrides} gives the JS function that replaces another function of the library, by name, or null.
     */
    public Object invoke(String libraryId, List<?> arguments, Function<String, Function<Object, Object>> overrides) {
        List<Object> args = new ArrayList<>(arguments);
        while (args.size() > maxArgs() && args.get(args.size() - 1) == null) {
            args.remove(args.size() - 1);
        }
        if (args.size() < minArgs() || args.size() > maxArgs()) {
            throw new IllegalArgumentException(libraryId + "." + signature() + ": expected " + (minArgs() == maxArgs() ? String.valueOf(minArgs())
                    : minArgs() + (maxArgs() == Integer.MAX_VALUE ? " or more" : ".." + maxArgs())) + " arguments, got " + args.size());
        }
        try {
            return normalize(body.call(new Args(libraryId + "." + name, args, overrides)));
        } catch (ClassCastException e) {
            throw new IllegalArgumentException(libraryId + "." + signature() + ": wrong argument type: " + e.getMessage(), e);
        }
    }

    /** Sets (and other collections) as Lists. */
    private static Object normalize(Object value) {
        if (value instanceof Collection<?> collection && !(value instanceof List)) {
            return new ArrayList<>(collection);
        }
        return value;
    }

    /** Arguments of a call, with typed accessors; out of range = null. */
    public record Args(String function, List<Object> values, Function<String, Function<Object, Object>> overrides) {

        public Args(String function, List<Object> values) {
            this(function, values, name -> null);
        }

        /** The one param function {@code name} of this library: the one that a JS helper file put in its place, else {@code own}. */
        @SuppressWarnings("unchecked")
        public <T, R> Function<T, R> current(String name, Function<T, R> own) {
            Function<Object, Object> override = overrides.apply(name);
            return override == null ? own : value -> (R) override.apply(value);
        }

        public int size() {
            return values.size();
        }

        public Object get(int i) {
            return i < values.size() ? values.get(i) : null;
        }

        public String string(int i) {
            Object value = get(i);
            return value == null ? null : value.toString();
        }

        public String string(int i, String defaultValue) {
            String value = string(i);
            return value == null ? defaultValue : value;
        }

        @SuppressWarnings({ "rawtypes", "unchecked" })
        public Map<String, Object> map(int i) {
            Object value = get(i);
            if (value == null || value instanceof Map) {
                return (Map) value;
            }
            throw new IllegalArgumentException(function + ": argument " + (i + 1) + " must be an object (Map), got " + value.getClass().getSimpleName());
        }

        @SuppressWarnings({ "rawtypes", "unchecked" })
        public List<Object> list(int i) {
            Object value = get(i);
            if (value == null || value instanceof List) {
                return (List) value;
            }
            throw new IllegalArgumentException(function + ": argument " + (i + 1) + " must be an array (List), got " + value.getClass().getSimpleName());
        }

        /** Arguments from {@code i} on, as strings. */
        public String[] strings(int from) {
            List<String> result = new ArrayList<>();
            for (int i = from; i < values.size(); i++) {
                Object value = values.get(i);
                if (value instanceof List<?> list) {
                    list.forEach(item -> result.add(String.valueOf(item)));
                } else if (value != null) {
                    result.add(value.toString());
                }
            }
            return result.toArray(new String[0]);
        }
    }
}
