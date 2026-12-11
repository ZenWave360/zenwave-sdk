package io.zenwave360.sdk.zdl.utils;

import io.zenwave360.sdk.utils.JSONPath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Command results of service methods: the errors of the method union, {@code @commitOn} and primitive return types
 * (spec:dsl-kotlin/command-outcomes#co-r12, spec:dsl-kotlin/command-outcomes#co-r13,
 * spec:dsl-kotlin/command-outcomes#co-r14).
 *
 * <p>Generators read {@code returnType}, {@code errors} and {@code commitOn}, never {@code outcomes}
 * (spec:dsl-kotlin/command-outcomes#co-r8).</p>
 */
public class ZDLCommandResultUtils {

    private static final Logger log = LoggerFactory.getLogger(ZDLCommandResultUtils.class);

    /** Java wrapper of the standard field types that are not valid as a generic type argument or a Java type. */
    private static final Map<String, String> JAVA_RETURN_TYPES = Map.of(
            "int", "Integer",
            "long", "Long",
            "float", "Float",
            "double", "Double",
            "boolean", "Boolean",
            "byte", "Byte",
            "Blob", "byte[]",
            "AnyBlob", "byte[]",
            "ImageBlob", "byte[]",
            "TextBlob", "String");

    /** {@code <Error>Exception}, unless the name already ends in {@code Exception} or {@code Error}. */
    public static String exceptionClassName(String errorName) {
        return exceptionClassName(errorName, false);
    }

    /**
     * {@code <Error>Exception}, unless the name already ends in {@code Exception}, or in {@code Error} for an error
     * with no output: an error that is an {@code output} named {@code *Error} gets {@code <Error>Exception} so the
     * exception does not take the name of its DTO.
     */
    public static String exceptionClassName(String errorName, boolean hasOutput) {
        if (errorName == null || errorName.isEmpty()) {
            return errorName;
        }
        if (errorName.endsWith("Exception") || (errorName.endsWith("Error") && !hasOutput)) {
            return errorName;
        }
        return errorName + "Exception";
    }

    /**
     * Errors of a method ({@code [{name, output}]} as in the model), each with its {@code exceptionName} and
     * {@code commit} (true when listed in {@code @commitOn}). Empty when none.
     */
    public static List<Map<String, Object>> methodErrors(Map<String, Object> method) {
        var errors = new ArrayList<Map<String, Object>>();
        var commitOn = JSONPath.get(method, "$.commitOn", List.<String>of());
        for (Map<String, Object> error : JSONPath.get(method, "$.errors", List.<Map<String, Object>>of())) {
            var copy = new LinkedHashMap<>(error);
            copy.put("exceptionName", exceptionClassName((String) error.get("name"), Boolean.TRUE.equals(error.get("output"))));
            copy.put("commit", commitOn.contains(error.get("name")));
            errors.add(copy);
        }
        return errors;
    }

    /** Exception class names of the method {@code commitOn}, in the order written. Empty when none. */
    public static List<String> commitOnExceptions(Map<String, Object> method) {
        var withOutput = JSONPath.get(method, "$.errors", List.<Map<String, Object>>of()).stream()
                .filter(error -> Boolean.TRUE.equals(error.get("output"))).map(error -> error.get("name")).toList();
        return JSONPath.get(method, "$.commitOn", List.<String>of()).stream().map(name -> exceptionClassName(name, withOutput.contains(name))).toList();
    }

    public static boolean hasErrors(Map<String, Object> method) {
        return !JSONPath.get(method, "$.errors", List.of()).isEmpty();
    }

    /** True when any method of the service declares errors. */
    public static boolean serviceHasErrors(Map<String, Object> service) {
        return !JSONPath.get(service, "$.methods[*].errors[*]", List.of()).isEmpty();
    }

    /**
     * Distinct errors of every service method, in declaration order: {@code {name, output, exceptionName, outputEntity}},
     * {@code outputEntity} being the {@code output} of that name, or null for an error with a message only.
     */
    public static List<Map<String, Object>> findAllErrors(Map<String, Object> zdl) {
        var errors = new LinkedHashMap<String, Map<String, Object>>();
        Map<String, Object> services = JSONPath.get(zdl, "$.services", Map.of());
        for (Object service : services.values()) {
            Map<String, Object> methods = JSONPath.get(service, "$.methods", Map.of());
            for (Object method : methods.values()) {
                for (Map<String, Object> error : methodErrors((Map<String, Object>) method)) {
                    var name = (String) error.get("name");
                    if (!errors.containsKey(name)) {
                        var outputEntity = Boolean.TRUE.equals(error.get("output")) ? JSONPath.get(zdl, "$.outputs." + name) : null;
                        error.remove("commit"); // per method, not per error
                        error.put("outputEntity", outputEntity);
                        errors.put(name, error);
                    }
                }
            }
        }
        return new ArrayList<>(errors.values());
    }

    /** spec:dsl-kotlin/command-outcomes#co-r13: a single (not array) {@code Blob}, {@code AnyBlob} or {@code ImageBlob} return, served as a file download. */
    public static boolean isBlobReturnType(Map<String, Object> method) {
        return method != null && method.get("returnType") instanceof String type && List.of("Blob", "AnyBlob", "ImageBlob").contains(type)
                && !Boolean.TRUE.equals(method.get("returnTypeIsArray"));
    }

    /**
     * True when the method returns a standard field type ({@code Long}, {@code Boolean}, ...): a return type that is
     * not an entity, input, output, enum or event of the model.
     */
    public static boolean isPrimitiveReturnType(Map<String, Object> method, Map<String, Object> zdl) {
        var returnType = (String) method.get("returnType");
        if (returnType == null) {
            return false;
        }
        for (String collection : List.of("allEntitiesAndEnums", "entities", "inputs", "outputs", "enums", "events")) {
            var types = JSONPath.get(zdl, "$." + collection);
            if (types instanceof Map<?, ?> map && map.containsKey(returnType)) {
                return false;
            }
            if (types instanceof Collection<?> c && c.contains(returnType)) {
                return false;
            }
        }
        return true;
    }

    /** HTTP status of an error when no {@code errors:} entry on the method HTTP annotation names it. */
    public static final int DEFAULT_ERROR_HTTP_STATUS = 422;

    /**
     * HTTP status of a method error: {@code @post(errors: { VoidFailed: 409 })} on the method HTTP annotation, else
     * {@link #DEFAULT_ERROR_HTTP_STATUS} (spec:dsl-kotlin/command-outcomes#co-r15).
     */
    public static int errorHttpStatus(Map<String, Object> method, String errorName) {
        var httpOption = ZDLHttpUtils.getHttpOption(method);
        Object status = httpOption != null ? JSONPath.get(httpOption, "$.httpOptions.errors." + errorName) : null;
        if (status instanceof Number number) {
            return number.intValue();
        }
        if (status != null) {
            try {
                return Integer.parseInt(String.valueOf(status).trim());
            } catch (NumberFormatException e) {
                // not a status: default
            }
        }
        return DEFAULT_ERROR_HTTP_STATUS;
    }

    /**
     * One exception handler entry per distinct error: {@code {name, output, exceptionName, outputEntity, status}}
     * (spec:dsl-kotlin/command-outcomes#co-r15). Methods are those of {@code operations} (OpenAPI operations, by
     * {@code operationId}) or, when null, every service method of the model. The first method declaring an error sets its
     * status ({@link #errorHttpStatus}); a different status in a later method is logged.
     */
    public static List<Map<String, Object>> errorHandlers(Map<String, Object> zdl, List<Map<String, Object>> operations) {
        if (zdl == null) {
            return List.of();
        }
        var methods = new ArrayList<Map<String, Object>>();
        if (operations == null) {
            Map<String, Object> services = JSONPath.get(zdl, "$.services", Map.of());
            for (Object service : services.values()) {
                Map<String, Object> serviceMethods = JSONPath.get(service, "$.methods", Map.of());
                serviceMethods.values().forEach(method -> methods.add((Map<String, Object>) method));
            }
        } else {
            for (Map<String, Object> operation : operations) {
                var method = ZDLFindUtils.findServiceMethod((String) operation.get("operationId"), zdl);
                if (method != null) {
                    methods.add(method);
                }
            }
        }
        var errors = new LinkedHashMap<String, Map<String, Object>>();
        for (Map<String, Object> method : methods) {
            for (Map<String, Object> error : methodErrors(method)) {
                var name = (String) error.get("name");
                int status = errorHttpStatus(method, name);
                if (errors.containsKey(name)) {
                    var first = errors.get(name).get("status");
                    if (!first.equals(status)) {
                        log.warn("Error {} has status {} in {} but {} in a previous method: the exception handler uses {}",
                                name, status, method.get("name"), first, first);
                    }
                    continue;
                }
                error.remove("commit");
                error.put("status", status);
                error.put("outputEntity", Boolean.TRUE.equals(error.get("output")) ? JSONPath.get(zdl, "$.outputs." + name) : null);
                errors.put(name, error);
            }
        }
        return new ArrayList<>(errors.values());
    }

    /** Java type of a return type: the wrapper of {@code long}, {@code int}, ..., {@code byte[]} for blobs, else the type. */
    public static String javaReturnType(String returnType) {
        return returnType == null ? null : JAVA_RETURN_TYPES.getOrDefault(returnType, returnType);
    }
}
