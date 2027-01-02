package io.zenwave360.sdk.utils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.apache.commons.lang3.RegExUtils;
import org.apache.commons.lang3.StringUtils;

public class NamingUtils {

    private static final Pattern WORD_BOUNDARY = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|[\\s_\\-.]+");

    /** Words of a camelCase, PascalCase, kebab-case or snake_case name, as written; digits stay with their word. Empty if null. */
    public static List<String> words(String name) {
        return name == null ? List.of() : WORD_BOUNDARY.splitAsStream(name.trim()).filter(word -> !word.isEmpty()).toList();
    }

    /**
     * {@code paymentMethods} to {@code Payment methods}. {@code caseMode}: {@code sentence} (default when null, first word capitalized),
     * {@code lower}, {@code title}. All-caps words of 2+ letters are acronyms and keep their case in every mode.
     */
    public static String humanize(String name, String caseMode) {
        if (name == null) {
            return null;
        }
        String mode = caseMode == null ? "sentence" : caseMode.toLowerCase(Locale.ROOT);
        if (!List.of("sentence", "lower", "title").contains(mode)) {
            throw new IllegalArgumentException("humanize: unknown case '" + mode + "' (valid: sentence, lower, title)");
        }
        var result = new ArrayList<String>();
        for (String word : words(name)) {
            boolean acronym = word.length() > 1 && word.equals(word.toUpperCase(Locale.ROOT)) && word.chars().anyMatch(Character::isLetter);
            if (acronym) {
                result.add(word);
                continue;
            }
            word = word.toLowerCase(Locale.ROOT);
            boolean capitalize = mode.equals("title") || (mode.equals("sentence") && result.isEmpty());
            result.add(capitalize ? StringUtils.capitalize(word) : word);
        }
        return String.join(" ", result);
    }

    public static String plural(String name) {
        return name + "s"; // good enough for now
    }

    public static String asJavaTypeName(String name) {
        return RegExUtils.removePattern((CharSequence) camelCase(name), "^(\\d+)");
    }

    public static String asInstanceName(String name) {
        if(name == null) {
            return null;
        }
        return StringUtils.uncapitalize(camelCase(name)).replaceAll("<", "").replaceAll(">", "");
    }

    public static String asPackageFolder(String text) {
        return text != null ? text.replaceAll("\\.", "/") : null;
    }

    public static String camelCase(String name) {
        if (name == null) {
            return null;
        }
        String[] tokens = RegExUtils.replaceAll(name, "[\\s-.]", " ").split(" ");
        for (int i = 0; i < tokens.length; i++) {
            if (StringUtils.isAllUpperCase(tokens[i])) {
                tokens[i] = tokens[i].toLowerCase();
            }
            tokens[i] = StringUtils.capitalize(tokens[i]);
        }
        return StringUtils.join(tokens);
    }

    public static String kebabCase(String value) {
        // value = value.replaceAll("([A-Z])([a-z])", "-$1$2").toLowerCase();
        value = value.replaceAll("([a-z])([A-Z])", "$1-$2");
        value = value.replaceAll(" ", "-");
        value = value.replaceAll("--", "-");
        return value.toLowerCase();
    }

    public static String humanReadable(String value) {
        // value = value.replaceAll("([A-Z])([a-z])", "-$1$2").toLowerCase();
        value = value.replaceAll("([a-z])([A-Z])", "$1-$2");
        value = value.replaceAll(" ", "-");
        value = value.replaceAll("--", "-");
        value = value.replaceAll("-", " ");
        return value;
    }


    public static String snakeCase(String value) {
        return kebabCase(value).replaceAll("-", "_");
    }
}
