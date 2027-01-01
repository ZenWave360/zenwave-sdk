package io.zenwave360.sdk.zdl.utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.utils.NamingUtils;

/** What a service method is for a UI, from its shape (spec:flows/template-sets#ts-r9). */
public class ZDLMethodRoleUtils {

    // the first word of the name: readBooking, but not readyBooking
    private static final Pattern GET_NAME = Pattern.compile("^(get|find|read|load|show)(?![a-z])");
    private static final Pattern QUERY_NAME = Pattern.compile("^(get|find|read|load|show|list|search|count)(?![a-z])");
    private static final Pattern DELETE_NAME = Pattern.compile("^(delete|remove)(?![a-z])");
    private static final Pattern UPDATE_NAME = Pattern.compile("^update(?![a-z])");

    private ZDLMethodRoleUtils() {}

    /** {@code list}, {@code create}, {@code get}, {@code delete}, {@code update}, {@code action} or {@code other}: the first that applies. */
    public static String methodRole(Map<String, Object> method, Map<String, Object> service, Map<String, Object> zdl) {
        if (method == null) {
            return "other";
        }
        String name = String.valueOf(method.get("name"));
        String http = httpMethod(method);
        boolean isGet = "get".equals(http);
        boolean hasId = method.get("paramId") != null;
        boolean hasInput = method.get("parameter") != null;
        boolean hasTransition = method.get("transition") != null;
        boolean returnsNothing = method.get("returnType") == null;

        if (isOn(JSONPath.get(method, "$.options.paginated")) || Boolean.TRUE.equals(method.get("returnTypeIsArray"))) {
            return "list";
        }
        if (!hasId) {
            return hasInput && !isGet ? "create" : "other";
        }
        if (!hasInput && !hasTransition && returnsAggregate(method, service, zdl) && (http == null || isGet)
                && (isGet || Boolean.TRUE.equals(method.get("returnTypeIsOptional")) || GET_NAME.matcher(name).find())) {
            return "get";
        }
        if (!hasInput && !hasTransition && ("delete".equals(http) || (returnsNothing && DELETE_NAME.matcher(name).find()))) {
            return "delete";
        }
        if (hasInput && !hasTransition && !isGet
                && (method.get("parameter").equals(aggregateName(service, zdl)) || UPDATE_NAME.matcher(name).find())) {
            return "update";
        }
        boolean isQuery = isGet || (!hasTransition && http == null && !returnsNothing && QUERY_NAME.matcher(name).find());
        return isQuery ? "other" : "action";
    }

    /** The end of the HTTP path, else the name of the method without the aggregate, in kebab-case. */
    public static String actionName(Map<String, Object> method, Map<String, Object> service, Map<String, Object> zdl) {
        if (method == null) {
            return null;
        }
        String path = ZDLHttpUtils.getPathFromMethod(method);
        List<String> words = NamingUtils.words(path.substring(path.lastIndexOf('}') + 1).replaceAll("[^\\p{L}\\p{N}]+", " "));
        return kebab(words.isEmpty() ? wordsWithoutAggregate((String) method.get("name"), aggregateName(service, zdl)) : words);
    }

    private static List<String> wordsWithoutAggregate(String name, String aggregate) {
        List<String> words = NamingUtils.words(name);
        List<String> ofAggregate = NamingUtils.words(aggregate);
        int at = Collections.indexOfSubList(lower(words), lower(ofAggregate));
        if (ofAggregate.isEmpty() || at < 0 || ofAggregate.size() == words.size()) {
            return words;
        }
        List<String> rest = new ArrayList<>(words);
        rest.subList(at, at + ofAggregate.size()).clear();
        return rest;
    }

    private static List<String> lower(List<String> words) {
        return words.stream().map(word -> word.toLowerCase(Locale.ROOT)).toList();
    }

    private static String kebab(List<String> words) {
        return String.join("-", lower(words));
    }

    /** The {@code from} states of the {@code @transition}; empty when any state is valid. */
    public static List<String> transitionFrom(Map<String, Object> method) {
        Object from = JSONPath.get(method, "$.transition.from");
        return from == null ? List.of() : from instanceof List<?> states ? states.stream().map(String::valueOf).toList() : List.of(from.toString());
    }

    /** The first aggregate of the service: for an {@code aggregate X (Root)}, its root entity. Null if none. */
    public static String aggregateName(Map<String, Object> service, Map<String, Object> zdl) {
        List<String> aggregates = Objects.requireNonNullElse(JSONPath.get(service, "$.aggregates"), List.of());
        if (aggregates.isEmpty()) {
            return null;
        }
        return Objects.requireNonNullElse(JSONPath.get(zdl, "$.aggregates['" + aggregates.get(0) + "'].aggregateRoot"), aggregates.get(0));
    }

    /** One instance of the aggregate of the service, optional or not. */
    static boolean returnsAggregate(Map<String, Object> method, Map<String, Object> service, Map<String, Object> zdl) {
        Object returnType = method.get("returnType");
        return returnType != null && !Boolean.TRUE.equals(method.get("returnTypeIsArray")) && returnType.equals(aggregateName(service, zdl));
    }

    /** An annotation with a value, or with none. */
    static boolean isOn(Object option) {
        return option != null && !Boolean.FALSE.equals(option);
    }

    private static String httpMethod(Map<String, Object> method) {
        Map<String, Object> http = ZDLHttpUtils.getHttpOption(method);
        return http == null ? null : (String) http.get("httpMethod");
    }
}
