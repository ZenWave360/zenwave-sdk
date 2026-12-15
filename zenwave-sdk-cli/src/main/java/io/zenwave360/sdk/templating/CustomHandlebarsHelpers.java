package io.zenwave360.sdk.templating;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;

import com.github.jknack.handlebars.Options;

import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.utils.NamingUtils;

import static org.apache.commons.lang3.StringUtils.repeat;
import static org.apache.commons.lang3.StringUtils.upperCase;

public class CustomHandlebarsHelpers {

    public static String date(Object props, Options options) {
        return DateTimeFormatter.ISO_ZONED_DATE_TIME.format(OffsetDateTime.now());
    }
    public static String populateProperty(Map property, Options options) {
        String type = (String) property.get("type");
        String format = (String) property.get("format");
        List<String> enums = (List) property.get("enum");
        if (enums != null && !enums.isEmpty()) {
            String otherEntity = (String) property.get("x--schema-name");
            String openApiModelNameSuffix = options.hash("openApiModelNameSuffix", "");
            if(otherEntity == null) {
                return "\"null\"";
            }
            return String.format("%s%s.%s", otherEntity, openApiModelNameSuffix, upperCase(enums.get(0)));
        }
        if ("date".equals(format)) {
            return "new Date()";
        }
        if ("date-time".equals(format)) {
            return "Instant.now()";
        }
        if ("integer".equals(type) && (StringUtils.isEmpty(format) || "int32".equals(format))) {
            return "1";
        }
        if ("integer".equals(type) && "int64".equals(format)) {
            return "1L";
        }
        if ("number".equals(type)) {
            return "BigDecimal.valueOf(0)";
        }
        if ("boolean".equals(type)) {
            return "true";
        }
        if ("array".equals(type)) {
            var items = (Map<String, Object>) property.get("items");
            var propertyName = (String) property.get("x--property-name");
            return "null";
        }
        if (property.get("x--schema-name") != null) {
            // root level #/component/schemas would be an entity or enum
            String otherEntity = (String) property.get("x--schema-name");
            String propertyName = (String) property.get("x--property-name");
            String openApiModelNameSuffix = options.hash("openApiModelNameSuffix", "");
            return "new " + otherEntity + openApiModelNameSuffix + "()";
        }
        return "\"aaa\"";
    }


    public static Object jsonPath(Object entity, Options options) throws IOException {
        String jsonPath = StringUtils.join(options.params, "");
        Object defaultValue = options.hash.get("default");
        return JSONPath.get(entity, jsonPath, defaultValue);
    }

    public static String partial(String context, Options options) {
        var baseDir = FilenameUtils.getPath(options.fn.filename());
        var baseDirTokens = List.of(baseDir.split("/"));
        while(context.startsWith("../")) {
            context = context.substring(3);
            baseDirTokens = baseDirTokens.subList(0, baseDirTokens.size() - 1);
        }
        var tokens = new ArrayList<String>();
        tokens.addAll(baseDirTokens);
        tokens.add(context);
        tokens.addAll(Arrays.stream(options.params).map(Object::toString).collect(Collectors.toList()));
        tokens.replaceAll(t -> t.replaceAll("^\\./", "").replaceAll("^/", "").replaceAll("/$", ""));
        return StringUtils.join(tokens, "/");
    }

    public static String concat(String context, Options options) {
        var tokens = new ArrayList<>();
        tokens.add(context);
        tokens.addAll(List.of(options.params));
        return StringUtils.join(tokens, "");
    }

    public static String path(String context, Options options) {
        var tokens = new ArrayList<>();
        tokens.add(context);
        tokens.addAll(List.of(options.params));
        return StringUtils.join(tokens, "/").replaceAll("/+", "/");
    }

    public static boolean eq(Object first, Options options) throws IOException {
        Object second = options.param(0);
        return Strings.CS.equals(String.valueOf(first), String.valueOf(second));
    }

    public static boolean neq(Object first, Options options) throws IOException {
        return !eq(first, options);
    }

    // ---- comparison: numbers or numeric strings compared numerically, else as strings; null is never greater/less

    public static boolean gt(Object first, Options options) {
        Integer c = compare(first, options.param(0, null));
        return c != null && c > 0;
    }

    public static boolean gte(Object first, Options options) {
        Integer c = compare(first, options.param(0, null));
        return c != null && c >= 0;
    }

    public static boolean lt(Object first, Options options) {
        Integer c = compare(first, options.param(0, null));
        return c != null && c < 0;
    }

    public static boolean lte(Object first, Options options) {
        Integer c = compare(first, options.param(0, null));
        return c != null && c <= 0;
    }

    private static Integer compare(Object first, Object second) {
        if (first == null || second == null) {
            return null;
        }
        java.math.BigDecimal a = asNumber(first);
        java.math.BigDecimal b = asNumber(second);
        if (a != null && b != null) {
            return a.compareTo(b);
        }
        return String.valueOf(first).compareTo(String.valueOf(second));
    }

    private static java.math.BigDecimal asNumber(Object value) {
        if (value instanceof Number || value instanceof CharSequence) {
            try {
                return new java.math.BigDecimal(value.toString().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    public static boolean startsWith(String first, Options options) throws IOException {
        String second = options.param(0);
        return Strings.CS.startsWith(first, second);
    }

    public static boolean endsWith(String first, Options options) throws IOException {
        String second = options.param(0);
        return Strings.CS.endsWith(first, second);
    }

    public static boolean contains(String first, Options options) throws IOException {
        String second = options.param(0);
        boolean ignoreCase = options.hash("ignoreCase", false);
        return ignoreCase? Strings.CI.contains(first, second) : Strings.CS.contains(first, second);
    }


    public static Object ifTruthy(final Object value, final Options options)
            throws IOException {
        if (isTruthy(value)) {
            return options.param(0, "");
        }
        return options.param(1, "");
    }

    public static boolean not(Object value, Options options) throws IOException {
        return !isTruthy(value);
    }

    public static boolean or(Object first, Options options) throws IOException {
        return isTruthy(first) || Stream.of(options.params).anyMatch(CustomHandlebarsHelpers::isTruthy);
    }

    public static boolean and(Object first, Options options) throws IOException {
        return isTruthy(first) && Stream.of(options.params).allMatch(CustomHandlebarsHelpers::isTruthy);
    }

    public static boolean isTruthy(Object value, Options options) throws IOException {
        return isTruthy(value);
    }

    public static boolean isFalsy(Object value, Options options) throws IOException {
        return !isTruthy(value);
    }

    private static boolean isTruthy(Object value) {
        if (value == null) {
            return false;
        }
        // empty collections, maps and arrays are falsy, as in handlebars #if
        if (value instanceof Collection<?> collection) {
            return !collection.isEmpty();
        }
        if (value instanceof Map<?, ?> map) {
            return !map.isEmpty();
        }
        if (value.getClass().isArray()) {
            return java.lang.reflect.Array.getLength(value) > 0;
        }
        if(value.toString().trim().equals("")) {
            return false;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        return !"false".equalsIgnoreCase(String.valueOf(value));
    }

    public static Object size(List list, Options options) throws IOException {
        return list != null? list.size() : 0;
    }

    public static Object uncapFirst(String text, Options options) throws IOException {
        return StringUtils.uncapitalize(text);
    }

    public static Object assign(final String variableName, final Options options) throws IOException {
        var context = options.context;
        while(context.parent() != null && context.parent().model() instanceof Map) {
            context = context.parent();
        }
        var model = (Map) context.model();
        if (options.params.length == 1) {
            if (options.param(0) != null) {
                model.put(variableName, options.param(0));
            } else {

            }
        } else {
            CharSequence finalValue = options.apply(options.fn);
            model.put(variableName, finalValue.toString().trim());
        }
        return null;
    }

    /**
     * Like assign, but always writes to the ROOT model of the template (top of the context chain),
     * so values set inside nested {{#each}} blocks are visible after the loop.
     */
    public static Object assignRoot(final String variableName, final Options options) throws IOException {
        var context = options.context;
        while (context.parent() != null) {
            context = context.parent();
        }
        if (!(context.model() instanceof Map)) {
            return null;
        }
        var model = (Map) context.model();
        if (options.params.length == 1) {
            if (options.param(0) != null) {
                model.put(variableName, options.param(0));
            }
        } else {
            CharSequence finalValue = options.apply(options.fn);
            model.put(variableName, finalValue.toString().trim());
        }
        return null;
    }

    public static boolean includes(Object collection, Options options) throws IOException {
        Object value = options.param(0);
        if (collection == null) {
            return false;
        }
        if (collection instanceof CharSequence) {
            return value != null && collection.toString().contains(String.valueOf(value));
        }
        if (collection instanceof Map) {
            return ((Map<?, ?>) collection).containsKey(value);
        }
        if (collection instanceof Collection) {
            return ((Collection<?>) collection).contains(value);
        }
        if (collection.getClass().isArray()) {
            int len = java.lang.reflect.Array.getLength(collection);
            for (int i = 0; i < len; i++) {
                if (Objects.equals(java.lang.reflect.Array.get(collection, i), value)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static List<Object> uniq(Object collection, Options options) throws IOException {
        if (collection == null) {
            return new ArrayList<>();
        }
        Collection<?> items = collection instanceof Collection ? (Collection<?>) collection
                : collection.getClass().isArray() ? Arrays.asList((Object[]) collection)
                : List.of(collection);
        String property = options.param(0, null);
        var seen = new HashSet<Object>();
        var result = new ArrayList<Object>();
        for (Object item : items) {
            Object key = item;
            if (property != null) {
                key = item instanceof Map ? ((Map<?, ?>) item).get(property) : JSONPath.get(item, property, null);
            }
            if (seen.add(key)) {
                result.add(item);
            }
        }
        return result;
    }

    public static List<String> split(String text, Options options) throws IOException {
        if (text == null) {
            return new ArrayList<>();
        }
        String separator = options.param(0, "");
        if (separator.isEmpty()) {
            return new ArrayList<>(List.of(text));
        }
        var result = new ArrayList<String>();
        int from = 0;
        int idx;
        while ((idx = text.indexOf(separator, from)) >= 0) {
            result.add(text.substring(from, idx));
            from = idx + separator.length();
        }
        result.add(text.substring(from));
        return result;
    }

    public static String regexReplace(String text, Options options) throws IOException {
        if (text == null) {
            return null;
        }
        String regex = options.param(0);
        String replacement = options.param(1, "");
        return text.replaceAll(regex, replacement);
    }

    public static String asInstanceName(String text, Options options) throws IOException {
        return NamingUtils.asInstanceName(text);
    }

    public static String asJavaTypeName(String text, Options options) throws IOException {
        return NamingUtils.asJavaTypeName(text);
    }

    /**
     * Exception class of a service method error, from its name or the error object ({@code {name, output}}):
     * {@code <Error>Exception}, unless the name ends in {@code Exception}, or in {@code Error} for an error with no output
     * (spec:dsl-kotlin/command-outcomes#co-r12, exposed to template sets per #co-r14).
     */
    public static String exceptionClassName(Object error, Options options) throws IOException {
        var name = error instanceof Map<?, ?> map ? (String) map.get("name") : error != null ? String.valueOf(error) : null;
        var hasOutput = error instanceof Map<?, ?> map && Boolean.TRUE.equals(map.get("output"));
        return io.zenwave360.sdk.zdl.utils.ZDLCommandResultUtils.exceptionClassName(name, hasOutput);
    }

    /** spec:dsl-kotlin/command-outcomes#co-r12: {@code [{name, output, exceptionName, commit}]}, empty when none. */
    public static List<Map<String, Object>> methodErrors(Map<String, Object> method, Options options) throws IOException {
        return io.zenwave360.sdk.zdl.utils.ZDLCommandResultUtils.methodErrors(method);
    }

    public static boolean serviceHasErrors(Map<String, Object> service, Options options) throws IOException {
        return io.zenwave360.sdk.zdl.utils.ZDLCommandResultUtils.serviceHasErrors(service);
    }

    /** Exception class names of {@code method.commitOn}, for the framework no-rollback attribute. */
    public static List<String> commitOnExceptions(Map<String, Object> method, Options options) throws IOException {
        return io.zenwave360.sdk.zdl.utils.ZDLCommandResultUtils.commitOnExceptions(method);
    }

    /** spec:dsl-kotlin/command-outcomes#co-r13: the method returns a standard field type, with no mapper call. */
    public static boolean isPrimitiveReturnType(Map<String, Object> method, Options options) throws IOException {
        return io.zenwave360.sdk.zdl.utils.ZDLCommandResultUtils.isPrimitiveReturnType(method, (Map) options.get("zdl"));
    }

    public static String asPackageFolder(String text, Options options) throws IOException {
        return NamingUtils.asPackageFolder(text);
    }

    public static String camelCase(String text, Options options) throws IOException {
        return text != null ? NamingUtils.camelCase(text) : null;
    }

    public static String kebabCase(String text, Options options) throws IOException {
        return text != null ? NamingUtils.kebabCase(text) : null;
    }

    public static String snakeCase(String text, Options options) throws IOException {
        return text != null ? NamingUtils.snakeCase(text) : null;
    }

    public static String joinWithTemplate(Object context, Options options) throws IOException {
        Collection<?> items = context instanceof Map? ((Map<?, ?>) context).entrySet() : (Collection<?>) context;
        String delimiter = options.hash("delimiter", "\n");
        boolean removeDuplicates = options.hash("removeDuplicates", false);
        if (removeDuplicates) {
            items = items.stream().distinct().collect(Collectors.toList());
        }
        return items.stream().map(token -> {
            try {
                return options.fn(token);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }).collect(Collectors.joining(delimiter));
    }

    public static String indent(String text, Options options) {
        var spaces = (int) options.hash("spaces", 0);
        return text.lines().map(l -> repeat(" ", spaces) + l).collect(Collectors.joining("\n"));
    }


    // ---- humanize

    private static final java.util.regex.Pattern WORD_BOUNDARY = java.util.regex.Pattern.compile("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|[\\s_\\-.]+");

    /**
     * camelCase, PascalCase, kebab-case and snake_case to words: {@code paymentMethods} to {@code Payment methods}.
     * Hash {@code case}: {@code sentence} (default, first word capitalized), {@code lower}, {@code title}. All-caps words
     * of 2+ letters are acronyms and keep their case in every mode ({@code HTTPStatus} to {@code HTTP status}).
     */
    public static String humanize(Object text, Options options) {
        if (text == null) {
            return null;
        }
        Object caseOption = options.hash("case", "sentence");
        String mode = String.valueOf(caseOption).toLowerCase(Locale.ROOT);
        if (!List.of("sentence", "lower", "title").contains(mode)) {
            throw new IllegalArgumentException("humanize: unknown case '" + mode + "' (valid: sentence, lower, title)");
        }
        var words = new ArrayList<String>();
        for (String word : WORD_BOUNDARY.split(text.toString().trim())) {
            if (!word.isEmpty()) {
                words.add(word);
            }
        }
        var result = new ArrayList<String>();
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            boolean acronym = word.length() > 1 && word.equals(word.toUpperCase(Locale.ROOT)) && word.chars().anyMatch(Character::isLetter);
            if (acronym) {
                result.add(word);
                continue;
            }
            word = word.toLowerCase(Locale.ROOT);
            boolean capitalize = mode.equals("title") || (mode.equals("sentence") && i == 0);
            result.add(capitalize ? StringUtils.capitalize(word) : word);
        }
        return String.join(" ", result);
    }

    // ---- arithmetic

    /** Sum of the arguments: integer if all are integers, else decimal. Usable as subexpression: {@code (add list.size 1)}. */
    public static Object add(Object first, Options options) {
        return arithmetic("add", first, options, (a, b) -> a.add(b));
    }

    public static Object subtract(Object first, Options options) {
        return arithmetic("subtract", first, options, (a, b) -> a.subtract(b));
    }

    public static Object multiply(Object first, Options options) {
        return arithmetic("multiply", first, options, (a, b) -> a.multiply(b));
    }

    /** Division, left to right; integer result if exact (and all integer args), else decimal. Division by zero is an error. */
    public static Object divide(Object first, Options options) {
        return arithmetic("divide", first, options, (a, b) -> {
            if (b.signum() == 0) {
                throw new IllegalArgumentException("divide: division by zero");
            }
            try {
                return a.divide(b);
            } catch (ArithmeticException e) {
                return a.divide(b, java.math.MathContext.DECIMAL64);
            }
        });
    }

    private static Object arithmetic(String name, Object first, Options options, java.util.function.BinaryOperator<java.math.BigDecimal> operation) {
        if (options.params.length == 0) {
            throw new IllegalArgumentException(name + ": expected at least 2 arguments");
        }
        boolean integral = isIntegral(first);
        java.math.BigDecimal result = toDecimal(name, 1, first);
        for (int i = 0; i < options.params.length; i++) {
            Object arg = options.params[i];
            integral &= isIntegral(arg);
            result = operation.apply(result, toDecimal(name, i + 2, arg));
        }
        result = result.stripTrailingZeros();
        if (result.scale() < 0) {
            result = result.setScale(0);
        }
        if (integral && result.scale() == 0) {
            return result.toBigInteger().bitLength() < 64 ? (Object) result.longValueExact() : result.toBigInteger();
        }
        return result;
    }

    private static boolean isIntegral(Object value) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long || value instanceof java.math.BigInteger) {
            return true;
        }
        if (value instanceof CharSequence) {
            return value.toString().trim().matches("[+-]?\\d+");
        }
        return false;
    }

    private static java.math.BigDecimal toDecimal(String name, int position, Object value) {
        if (value == null) {
            throw new IllegalArgumentException(name + ": argument " + position + " is null (expected a number)");
        }
        try {
            if (value instanceof java.math.BigDecimal decimal) {
                return decimal;
            }
            if (value instanceof java.math.BigInteger integer) {
                return new java.math.BigDecimal(integer);
            }
            if (value instanceof Number || value instanceof CharSequence) {
                return new java.math.BigDecimal(value.toString().trim());
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new IllegalArgumentException(name + ": argument " + position + " is not a number: '" + value + "'");
    }

}
