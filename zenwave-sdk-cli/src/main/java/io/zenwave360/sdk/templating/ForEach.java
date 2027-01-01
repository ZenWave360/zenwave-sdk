package io.zenwave360.sdk.templating;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import io.zenwave360.sdk.templating.sets.TemplateSetException;

/**
 * A template rendered once per element of a list: {@code expression} is a {@code {{...}}} expression whose value is the
 * list, {@code as} the name of the element in the model, {@code entry} names the manifest entry in error messages
 * (spec:flows/template-sets#ts-r1).
 */
public record ForEach(String expression, String as, String entry) {

    private static final Pattern EXPRESSION = Pattern.compile("\\{\\{\\{?~?\\s*([^\\s{}#/^>!&~](?:(?!\\{\\{|}}).)*?)\\s*~?}}}?", Pattern.DOTALL);
    private static final Pattern LITERAL_SEGMENT = Pattern.compile("\\[[^]]*]");

    /** True if the text is exactly one {@code {{...}}} expression: no text around it, no block, partial or comment. */
    public static boolean isExpression(String text) {
        return EXPRESSION.matcher(text.trim()).matches();
    }

    /** The expression as a param of another helper: {@code {{fn x}}} is {@code (fn x)}, {@code {{zdl.entities}}} is {@code zdl.entities}. */
    String asParam(java.util.function.Predicate<String> isHelper) {
        var matcher = EXPRESSION.matcher(expression.trim());
        if (!matcher.matches()) {
            throw new TemplateSetException(entry + ".forEach: '" + expression + "' is not one {{...}} expression");
        }
        String call = matcher.group(1);
        boolean hasParams = LITERAL_SEGMENT.matcher(call).replaceAll("_").matches("(?s).*\\s.*");
        return hasParams || isHelper.test(call) ? "(" + call + ")" : call;
    }

    /** The elements of the value of the expression: of a map its values, none when null. */
    Collection<?> elements(Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof Map<?, ?> map) {
            return map.values();
        }
        if (value instanceof Collection<?> collection) {
            return collection;
        }
        String type = value instanceof CharSequence ? "a string" : value instanceof Number ? "a number" : value instanceof Boolean ? "a boolean"
                : value.getClass().getSimpleName();
        throw new TemplateSetException(entry + ".forEach: forEach must return a list, it returned " + type + " ('" + expression + "')");
    }

    /** Fails when two elements write the same file: only the last one would be left (spec:flows/template-sets#ts-r5). */
    public static void checkTargets(List<TemplateOutput> outputs) {
        Map<String, ForEach> targets = new HashMap<>();
        List<String> errors = new ArrayList<>();
        for (TemplateOutput output : outputs) {
            ForEach forEach = output.getForEach();
            ForEach previous = forEach != null ? targets.putIfAbsent(output.getTargetFile(), forEach) : null;
            if (previous != null) {
                errors.add(forEach.entry + ".target: two elements write the same file '" + output.getTargetFile() + "'"
                        + (previous.entry.equals(forEach.entry) ? "" : ", the other one is of " + previous.entry));
            }
        }
        if (!errors.isEmpty()) {
            throw new TemplateSetException(errors.stream().distinct().toList());
        }
    }
}
