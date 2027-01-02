package io.zenwave360.sdk.zdl.utils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import io.zenwave360.sdk.utils.JSONPath;

/** The form of an entity or an input, as data (spec:flows/template-sets#ts-r13). */
public class ZDLFormUtils {

    private final Map<String, Object> zdl;
    private final Function<Map<String, Object>, String> controlKind;
    private final Map<String, Map<String, Object>> types = new LinkedHashMap<>();

    private ZDLFormUtils(Map<String, Object> zdl, Function<Map<String, Object>, String> controlKind) {
        this.zdl = zdl;
        this.controlKind = controlKind;
    }

    /** {@code {type, items, types}}; {@code controlKind} gives the control of each field. */
    public static Map<String, Object> formModel(String typeName, Map<String, Object> zdl, Function<Map<String, Object>, String> controlKind) {
        ZDLFormUtils form = new ZDLFormUtils(zdl, controlKind);
        Map<String, Object> type = form.type(typeName);
        if (type == null) {
            throw new IllegalArgumentException("form of " + typeName + ": it is not an entity, an input or an output of the model");
        }
        List<Map<String, Object>> items = form.fields(type, false, List.of());
        List<Map<String, Object>> relationships = JSONPath.get(type, "$.relationships", List.of());
        for (Map<String, Object> relationship : relationships) {
            if (Boolean.TRUE.equals(relationship.get("ownerSide")) && relationship.get("fieldName") != null) {
                items.add(form.relationship(relationship, typeName));
            }
        }
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("type", typeName);
        model.put("items", items);
        model.put("types", new ArrayList<>(form.types.values()));
        return model;
    }

    /** An item per field, without the one of the {@code @lifecycle}: transitions change it. */
    private List<Map<String, Object>> fields(Map<String, Object> type, boolean isOptional, List<String> path) {
        Object lifecycleField = JSONPath.get(type, "$.options.lifecycle.field");
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> field : fieldsOf(type)) {
            if (!Objects.equals(field.get("name"), lifecycleField)) {
                items.add(field(isOptional ? withoutRequired(field) : field, path));
            }
        }
        return items;
    }

    private Map<String, Object> field(Map<String, Object> field, List<String> path) {
        String name = (String) field.get("name");
        String type = (String) field.get("type");
        boolean isArray = Boolean.TRUE.equals(field.get("isArray"));
        Map<String, Object> validations = validations(field);
        if (isNested(field)) {
            if (isArray && !path.isEmpty()) {
                throw new IllegalArgumentException("form: " + String.join(".", path) + "." + name + " is a collection inside a nested type, not supported");
            }
            return nested(name, type, isArray, validations, path);
        }
        Map<String, Object> item = item(isArray ? "values" : "field", name, validations);
        item.put("field", field);
        item.put("control", controlKind.apply(field));
        return item;
    }

    private Map<String, Object> relationship(Map<String, Object> relationship, String owner) {
        String name = (String) relationship.get("fieldName");
        String type = (String) relationship.get("otherEntityName");
        boolean isCollection = Boolean.TRUE.equals(relationship.get("isCollection"));
        Map<String, Object> validations = validations(relationship);
        Map<String, Object> other = type(type);
        if (other == null) {
            throw new IllegalArgumentException("form of " + owner + ": " + name + " is a " + type + ", which is not in the model");
        }
        if (!isCollection && isAggregate(type, other)) {
            Map<String, Object> item = item("ref", name + "Id", validations);
            item.put("type", type);
            item.put("relationship", name);
            return item;
        }
        return nested(name, type, isCollection, validations, List.of());
    }

    private boolean isAggregate(String type, Map<String, Object> entity) {
        return ZDLMethodRoleUtils.isOn(JSONPath.get(entity, "$.options.aggregate")) || ZDLFindUtils.isAggregateRoot(zdl, type);
    }

    private Map<String, Object> nested(String name, String type, boolean isCollection, Map<String, Object> validations, List<String> path) {
        List<String> nestedPath = new ArrayList<>(path);
        nestedPath.add(type);
        if (path.contains(type)) {
            throw new IllegalArgumentException("form: " + String.join(" -> ", nestedPath) + " contains itself, not supported");
        }
        boolean isOptional = !isCollection && !validations.containsKey("required");
        Map<String, Object> model = type(type);
        List<Map<String, Object>> items = fields(model, isOptional, nestedPath);
        List<String> requiredNames = requiredNames(model);

        Map<String, Object> merged = types.get(type);
        if (merged == null || (Boolean.TRUE.equals(merged.get("optional")) && !isOptional)) {
            merged = new LinkedHashMap<>();
            merged.put("type", type);
            merged.put("items", items);
            merged.put("optional", isOptional);
            merged.put("requiredNames", requiredNames);
            types.put(type, merged);
        }

        Map<String, Object> item = item(isCollection ? "rows" : "object", name, validations);
        item.put("type", type);
        item.put("items", items);
        if (!isCollection) {
            item.put("requiredNames", requiredNames);
        }
        return item;
    }

    /** What has to be filled in when something of the object is: not a {@code Boolean}, whose checkbox always has a value. */
    private List<String> requiredNames(Map<String, Object> type) {
        Object lifecycleField = JSONPath.get(type, "$.options.lifecycle.field");
        return fieldsOf(type).stream()
                .filter(field -> validations(field).containsKey("required") && !"boolean".equalsIgnoreCase((String) field.get("type")))
                .map(field -> (String) field.get("name")).filter(name -> !name.equals(lifecycleField)).toList();
    }

    private static Map<String, Object> item(String kind, String name, Map<String, Object> validations) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("kind", kind);
        item.put("name", name);
        item.put("required", validations.containsKey("required"));
        item.put("validations", validations);
        return item;
    }

    private boolean isNested(Map<String, Object> field) {
        return !Boolean.TRUE.equals(field.get("isEnum")) && type((String) field.get("type")) != null;
    }

    /** The entity, input or output of that name, or null. */
    private Map<String, Object> type(String name) {
        return ZDLRuleUtils.findType(name, zdl);
    }

    private static List<Map<String, Object>> fieldsOf(Map<String, Object> type) {
        Map<String, Map<String, Object>> fields = JSONPath.get(type, "$.fields", Map.of());
        return new ArrayList<>(fields.values());
    }

    private static Map<String, Object> validations(Map<String, Object> element) {
        return Objects.requireNonNullElse((Map<String, Object>) element.get("validations"), Map.of());
    }

    private static Map<String, Object> withoutRequired(Map<String, Object> field) {
        Map<String, Object> copy = new LinkedHashMap<>(field);
        Map<String, Object> validations = new LinkedHashMap<>(validations(field));
        validations.remove("required");
        copy.put("validations", validations);
        return copy;
    }
}
