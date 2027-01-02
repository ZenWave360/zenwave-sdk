package io.zenwave360.sdk.zdl.utils;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.apache.commons.lang3.StringUtils;

import io.zenwave360.sdk.utils.JSONPath;

/**
 * Business rules of a ZDL method, and the references from generated code to them: {@code docs/models/bookings.zdl#rules.Booking.oneSlotPerBooking}.
 * The anchor is the path of the rule in the parsed model: {@code rules}, then its key, {@code <Aggregate>.<name>},
 * or only the name when its block has no aggregate.
 */
public class ZDLRuleUtils {

    private ZDLRuleUtils() {}

    /**
     * Business rules a method names, from {@code @rules(...)} then deprecated {@code @policy(...)}, without duplicates.
     * Looks up {@code $.rules.<name>}, falling back to {@code $.policies.<name>} for older parsers.
     */
    public static List<Map> methodRules(Map<String, Object> method, Map<String, Object> zdl) {
        var names = new LinkedHashSet<String>();
        names.addAll(methodOptionValues(method, "rules"));
        names.addAll(methodOptionValues(method, "policy"));
        var resolved = new LinkedHashSet<Map>();
        names.forEach(name -> resolved.addAll(lookupNamedRule(zdl, name)));
        return new ArrayList<>(resolved);
    }

    /**
     * Rules of an entity, input or output: those of {@code rules (Type)}, then those that the type and its fields name in
     * {@code @rules}, without duplicates (spec:flows/template-sets#ts-r7).
     */
    public static List<Map> typeRules(String typeName, Map<String, Object> zdl) {
        var rules = new LinkedHashSet<Map>();
        for (String source : List.of("$.rules", "$.policies")) {
            Map<String, Map> all = Objects.requireNonNullElse(JSONPath.get(zdl, source), Map.of());
            all.values().stream().filter(rule -> typeName != null && typeName.equals(rule.get("aggregate"))).forEach(rules::add);
        }
        var type = findType(typeName, zdl);
        if (type != null) {
            rules.addAll(methodRules(type, zdl));
            JSONPath.get(type, "$.fields", Map.<String, Map<String, Object>>of()).values().forEach(field -> rules.addAll(methodRules(field, zdl)));
        }
        return new ArrayList<>(rules);
    }

    /** The entity, input or output of that name, or null. */
    static Map<String, Object> findType(String name, Map<String, Object> zdl) {
        for (String collection : List.of("entities", "inputs", "outputs")) {
            Map<String, Map<String, Object>> types = zdl == null ? null : (Map) zdl.get(collection);
            if (types != null && types.get(name) != null) {
                return types.get(name);
            }
        }
        return null;
    }

    public static String ruleKey(Map<?, ?> rule) {
        var aggregate = rule.get("aggregate");
        return aggregate == null || aggregate.toString().isBlank() ? String.valueOf(rule.get("name")) : aggregate + "." + rule.get("name");
    }

    public static String ruleRef(Map<?, ?> rule, String zdlFile, String targetFolder) {
        return displayPath(zdlFile, targetFolder) + "#rules." + ruleKey(rule);
    }

    /** The text of a rule in one line, for a line comment. */
    public static String ruleText(Map<?, ?> rule) {
        return StringUtils.normalizeSpace(String.valueOf(rule.get("value")));
    }

    private static List<String> methodOptionValues(Map<String, Object> method, String optionName) {
        Object values = JSONPath.get(method, "optionsList[?(@.name == '" + optionName + "')].value", Collections.emptyList());
        var names = new ArrayList<String>();
        collectRuleNames(names, values);
        return names;
    }

    private static void collectRuleNames(List<String> names, Object value) {
        if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                collectRuleNames(names, item);
            }
        } else if (value instanceof String name && !name.isBlank()) {
            names.add(name);
        }
    }

    /**
     * The model keys a rule by {@code <Aggregate>.<name>} when its block has an aggregate, else by name.
     * Tries the exact key in {@code $.rules}, then {@code $.policies}, then every entry named like the bare name.
     */
    private static List<Map> lookupNamedRule(Map zdl, String name) {
        Map rules = JSONPath.get(zdl, "$.rules", Collections.emptyMap());
        Map policies = JSONPath.get(zdl, "$.policies", Collections.emptyMap());
        for (Map source : Arrays.asList(rules, policies)) {
            if (source != null && source.get(name) instanceof Map found) {
                return List.of(found);
            }
        }
        var matches = new ArrayList<Map>();
        for (Map source : Arrays.asList(rules, policies)) {
            if (source == null) {
                continue;
            }
            for (Object entry : source.values()) {
                if (entry instanceof Map rule && name.equals(rule.get("name")) && !matches.contains(rule)) {
                    matches.add(rule);
                }
            }
        }
        return matches;
    }

    /** The ZDL as seen from the generated project, never an absolute path of this machine nor the query of a URL. */
    static String displayPath(String zdlFile, String targetFolder) {
        if (zdlFile == null || zdlFile.isBlank()) {
            return "";
        }
        if (zdlFile.startsWith("classpath:")) {
            return zdlFile.substring("classpath:".length()).replaceFirst("^/+", "");
        }
        if (zdlFile.matches("^[a-zA-Z][a-zA-Z0-9+.-]+://.*") && !zdlFile.startsWith("file:")) {
            return zdlFile.replaceFirst("[?#].*$", "").replaceFirst("://[^/@]*@", "://");
        }
        var file = zdlFile.replaceFirst("^file:/*(?=[a-zA-Z]:)", "").replaceFirst("^file:/*", "/").replace('\\', '/');
        try {
            var project = Path.of(targetFolder == null || targetFolder.isBlank() ? "." : targetFolder).toAbsolutePath().normalize();
            return project.relativize(Path.of(file).toAbsolutePath().normalize()).toString().replace('\\', '/');
        } catch (InvalidPathException e) {
            return file.substring(file.lastIndexOf('/') + 1);
        } catch (IllegalArgumentException e) { // another drive
            return file.substring(file.lastIndexOf('/') + 1);
        }
    }
}
