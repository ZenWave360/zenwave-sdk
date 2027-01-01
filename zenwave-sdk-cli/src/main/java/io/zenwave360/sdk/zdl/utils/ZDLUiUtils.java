package io.zenwave360.sdk.zdl.utils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.lang3.math.NumberUtils;

import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.utils.NamingUtils;

/** What the ZDL says of a UI, as data: services with {@code @ui}, where a command goes afterwards, and the control of a field. */
public class ZDLUiUtils {

    private static final Pattern PARAMETER = Pattern.compile("\\{([^}]+)}");
    private static final String REDIRECT = "redirect:";

    private ZDLUiUtils() {}

    /** spec:flows/template-sets#ts-r10 */
    public static List<Map<String, Object>> services(Map<String, Object> zdl) {
        Map<String, Map<String, Object>> services = Objects.requireNonNullElse(JSONPath.get(zdl, "$.services"), Map.of());
        return services.values().stream().filter(service -> ZDLMethodRoleUtils.isOn(JSONPath.get(service, "$.options.ui"))).toList();
    }

    /** The entity whose pages a service has: its first aggregate, or the root of it. Null if none (spec:flows/template-sets#ts-r17). */
    public static Map<String, Object> aggregate(Map<String, Object> service, Map<String, Object> zdl) {
        String name = ZDLMethodRoleUtils.aggregateName(service, zdl);
        return name == null ? null : JSONPath.get(zdl, "$.entities['" + name + "']");
    }

    /** The name of the service without {@code Service}: two services of one aggregate do not share it (spec:flows/template-sets#ts-r17). */
    public static String serviceName(Map<String, Object> service) {
        String name = String.valueOf(service.get("name"));
        return name.length() > "Service".length() && name.endsWith("Service") ? name.substring(0, name.length() - "Service".length()) : name;
    }

    /** The aggregate in a text, {@code subscription} (spec:flows/template-sets#ts-r17). */
    public static String aggregateLabel(Map<String, Object> service, Map<String, Object> zdl) {
        Map<String, Object> aggregate = aggregate(service, zdl);
        return aggregate == null ? null : NamingUtils.humanize(String.valueOf(aggregate.get("name")), "lower");
    }

    /**
     * The name of the pages of a service: its aggregates, {@code Subscriptions}, when it has the name of the aggregate or of the end of it; else
     * its own, {@code Staff desk} (spec:flows/template-sets#ts-r17).
     */
    public static String serviceTitle(Map<String, Object> service, Map<String, Object> zdl) {
        Map<String, Object> aggregate = aggregate(service, zdl);
        String name = serviceName(service);
        boolean isOfAggregate = aggregate != null && String.valueOf(aggregate.get("name")).endsWith(name);
        return NamingUtils.humanize(isOfAggregate ? String.valueOf(aggregate.get("classNamePlural")) : name, null);
    }

    /** The field of the {@code @lifecycle} of the aggregate, null without one (spec:flows/template-sets#ts-r17). */
    public static String statusField(Map<String, Object> service, Map<String, Object> zdl) {
        Map<String, Object> aggregate = aggregate(service, zdl);
        return aggregate == null ? null : JSONPath.get(aggregate, "$.options.lifecycle.field") instanceof String field ? field : null;
    }

    /**
     * {@code [{name, type}]}, the key of the page of a method: the id, with a null type, or the natural id fields. Empty without an id
     * (spec:flows/template-sets#ts-r17).
     */
    public static List<Map<String, Object>> key(Map<String, Object> method, Map<String, Object> service, Map<String, Object> zdl) {
        if (method.get("paramId") == null) {
            return List.of();
        }
        if (!Boolean.TRUE.equals(method.get("naturalId"))) {
            return List.of(keyField("id", null));
        }
        Map<String, Object> aggregate = aggregate(service, zdl);
        List<Map<String, Object>> fields = new ArrayList<>();
        if (aggregate != null) {
            ZDLFindUtils.naturalIdFields(aggregate).forEach(field -> fields.add(keyField(field.get("name"), field.get("type"))));
        }
        if (fields.isEmpty()) {
            throw new IllegalArgumentException("@ui of " + service.get("name") + "." + method.get("name") + "(@natural id): "
                    + (aggregate == null ? "the service" : aggregate.get("name")) + " has no @naturalId field");
        }
        return fields;
    }

    private static Map<String, Object> keyField(Object name, Object type) {
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("name", name);
        field.put("type", type);
        return field;
    }

    /**
     * {@code {onSuccess, onFailure}} of the {@code @ui} of a command, checked; {@code pages} is {@code {list, details}}, the pages of the service, null to
     * look for them by role (spec:flows/template-sets#ts-r11).
     */
    public static Map<String, Object> navigation(Map<String, Object> method, Map<String, Object> service, Map<String, Object> zdl, Map<String, Object> pages) {
        return new Navigation(method, service, zdl, pages).read();
    }

    private static final class Navigation {
        final Map<String, Object> method;
        final Map<String, Object> service;
        final Map<String, Object> entity;
        final boolean hasList;
        final boolean hasDetails;
        final boolean returnsAggregate;
        final boolean isDelete;

        Navigation(Map<String, Object> method, Map<String, Object> service, Map<String, Object> zdl, Map<String, Object> pages) {
            this.method = method;
            this.service = service;
            String aggregate = ZDLMethodRoleUtils.aggregateName(service, zdl);
            this.entity = aggregate == null ? null : JSONPath.get(zdl, "$.entities['" + aggregate + "']");
            this.returnsAggregate = ZDLMethodRoleUtils.returnsAggregate(method, service, zdl);
            this.isDelete = "delete".equals(ZDLMethodRoleUtils.methodRole(method, service, zdl));
            if (pages != null) {
                this.hasList = ZDLMethodRoleUtils.isOn(pages.get("list"));
                this.hasDetails = ZDLMethodRoleUtils.isOn(pages.get("details"));
            } else {
                Map<String, Map<String, Object>> methods = JSONPath.get(service, "$.methods", Map.of());
                this.hasList = methods.values().stream()
                        .anyMatch(m -> m.get("paramId") == null && "list".equals(ZDLMethodRoleUtils.methodRole(m, service, zdl)));
                this.hasDetails = methods.values().stream().anyMatch(m -> "get".equals(ZDLMethodRoleUtils.methodRole(m, service, zdl)));
            }
        }

        Map<String, Object> read() {
            Object onSuccess = JSONPath.get(method, "$.options.ui.onSuccess");
            Map<String, Object> navigation = new LinkedHashMap<>();
            navigation.put("onSuccess", onSuccess == null ? byDefault() : target("onSuccess", onSuccess.toString(), true));
            navigation.put("onFailure", onFailure());
            return navigation;
        }

        /** spec:roadmap/ui-navigation#un-r1: a deleted aggregate has no details to show, also when it is returned. */
        private Map<String, Object> byDefault() {
            String page = returnsAggregate && hasDetails && !isDelete ? "details" : hasList ? "list" : null;
            return target(page, page != null, false, List.of());
        }

        private List<Map<String, Object>> onFailure() {
            Object written = JSONPath.get(method, "$.options.ui.onFailure");
            if (written != null && !(written instanceof Map)) {
                throw error("onFailure", "must be a page for each error, { Error: \"page\" }, it is '" + written + "'");
            }
            List<Map<String, Object>> errors = ZDLCommandResultUtils.methodErrors(method);
            List<Map<String, Object>> failures = new ArrayList<>();
            Objects.requireNonNullElse((Map<?, ?>) written, Map.of()).forEach((name, page) -> {
                var error = errors.stream().filter(e -> name.equals(e.get("name"))).findFirst()
                        .orElseThrow(() -> error("onFailure", name + " is not an error of the method (" + names(errors.stream().map(e -> e.get("name"))) + ")"));
                Map<String, Object> failure = new LinkedHashMap<>();
                failure.put("error", name);
                failure.put("exceptionName", error.get("exceptionName"));
                failure.putAll(target("onFailure", String.valueOf(page), false));
                failures.add(failure);
            });
            return failures;
        }

        private Map<String, Object> target(String when, String written, boolean isSuccess) {
            boolean redirect = written.trim().startsWith(REDIRECT);
            String page = redirect ? written.trim().substring(REDIRECT.length()).trim() : written.trim();
            if (page.startsWith("/")) {
                if (!redirect) {
                    throw error(when, "\"" + page + "\" is a path, valid only with redirect:");
                }
                return target("path", true, true, parts(when, page, isSuccess && returnsAggregate));
            }
            String listPage = entity == null ? null : entity.get("instanceNamePlural") + "List";
            String detailsPage = entity == null ? null : entity.get("instanceName") + "Details";
            if (page.equals(listPage)) {
                if (!hasList) {
                    throw error(when, service.get("name") + " has no page " + page + ", it needs a list method");
                }
                return target("list", redirect, true, List.of());
            }
            if (page.equals(detailsPage)) {
                if (!hasDetails) {
                    throw error(when, service.get("name") + " has no page " + page + ", it needs a get method");
                }
                if (method.get("paramId") == null && !(isSuccess && returnsAggregate)) {
                    throw error(when, page + " needs an id to show, and the method has none");
                }
                return target("details", redirect, true, List.of());
            }
            throw error(when, "unknown page \"" + page + "\", expected " + (entity == null ? "" : listPage + ", " + detailsPage + " or ") + "redirect:/path");
        }

        private static Map<String, Object> target(String page, boolean redirect, boolean written, List<Map<String, Object>> parts) {
            Map<String, Object> target = new LinkedHashMap<>();
            target.put("page", page);
            target.put("redirect", redirect);
            target.put("written", written);
            target.put("parts", parts);
            return target;
        }

        /** spec:roadmap/ui-navigation#un-r6: the texts of a path and its parameters, each with where its value is. */
        private List<Map<String, Object>> parts(String when, String path, boolean hasResult) {
            List<String> key = key();
            List<String> base = JSONPath.get(service, "$.options.ui") instanceof String ui ? ZDLHttpUtils.getPathParams(ui) : List.of();
            Map<String, Object> fields = hasResult && entity != null ? JSONPath.get(entity, "$.fields", Map.of()) : Map.of();
            List<Map<String, Object>> parts = new ArrayList<>();
            Matcher matcher = PARAMETER.matcher(path);
            int last = 0;
            while (matcher.find()) {
                String name = matcher.group(1);
                String from = key.contains(name) ? "key" : base.contains(name) ? "base" : hasResult && (name.equals("id") || fields.containsKey(name)) ? "result" : null;
                if (from == null) {
                    throw error(when, "unknown parameter {" + name + "} in \"" + path + "\", expected one of the key of the method (" + names(key.stream())
                            + "), of the path of the service (" + names(base.stream()) + ")"
                            + (hasResult ? " or a field of " + entity.get("name") : ""));
                }
                if (matcher.start() > last) {
                    parts.add(Map.of("text", path.substring(last, matcher.start())));
                }
                Map<String, Object> param = new LinkedHashMap<>();
                param.put("param", name);
                param.put("from", from);
                parts.add(param);
                last = matcher.end();
            }
            if (last < path.length()) {
                parts.add(Map.of("text", path.substring(last)));
            }
            return parts;
        }

        /** spec:roadmap/ui-navigation#un-r5: the id, or the natural id fields. */
        private List<String> key() {
            if (method.get("paramId") == null) {
                return List.of();
            }
            return Boolean.TRUE.equals(method.get("naturalId"))
                    ? ZDLFindUtils.naturalIdFields(entity).stream().map(field -> (String) field.get("name")).toList()
                    : List.of((String) method.get("paramId"));
        }

        private static String names(Stream<?> names) {
            String text = names.map(String::valueOf).collect(Collectors.joining(", "));
            return text.isEmpty() ? "none" : text;
        }

        private IllegalArgumentException error(String when, String problem) {
            return new IllegalArgumentException("@ui " + when + " of " + service.get("name") + "." + method.get("name") + ": " + problem);
        }
    }

    /** spec:flows/template-sets#ts-r12 */
    public static String controlKind(Map<String, Object> field) {
        if (JSONPath.get(field, "$.options.widget") instanceof String widget) {
            return widget;
        }
        if (Boolean.TRUE.equals(JSONPath.get(field, "$.isEnum"))) {
            return "select";
        }
        return switch (String.valueOf(JSONPath.<Object>get(field, "$.type"))) {
            case "Boolean", "boolean" -> "checkbox";
            case "Integer", "Long", "int", "long" -> "number";
            case "BigDecimal", "Float", "Double", "float", "double" -> "decimal";
            case "LocalDate" -> "date";
            case "LocalDateTime", "Instant" -> "datetime-local";
            case "LocalTime" -> "time";
            case "TextBlob" -> "textarea";
            case "String" -> NumberUtils.toInt(String.valueOf(JSONPath.<Object>get(field, "$.validations.maxlength.value")), 0) > 255 ? "textarea" : "text";
            case "Blob", "AnyBlob", "ImageBlob" -> "file";
            default -> "text";
        };
    }

}
