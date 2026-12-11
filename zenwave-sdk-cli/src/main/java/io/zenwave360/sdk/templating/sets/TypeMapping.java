package io.zenwave360.sdk.templating.sets;

import java.util.Map;
import java.util.Set;

/**
 * ZDL type mapping of a section {@code types:} map, used by the {@code mapType} helper. Special keys:
 * <ul>
 * <li>{@code array}: pattern with {@code {{type}}}, applied when the field {@code isArray} (default {@code {{type}}[]}).</li>
 * <li>{@code optional}: pattern with {@code {{type}}}, applied to a field whose {@code validations} do not contain
 * {@code required} (fields not marked {@code required} in ZDL). Not applied to a bare type name or to a map without
 * {@code validations}.</li>
 * </ul>
 * ZDL has no map syntax: {@code Map} is a plain type name, map it like any other ({@code Map: "Record<string, unknown>"}).
 * Without {@code types:} (null) types are returned unchanged, arrays included.
 */
public final class TypeMapping {

    public static final String ARRAY = "array";
    public static final String OPTIONAL = "optional";
    public static final Set<String> SPECIAL_KEYS = Set.of(ARRAY, OPTIONAL);
    static final String DEFAULT_ARRAY = "{{type}}[]";

    private TypeMapping() {
    }

    /** Scalar mapping: mapped type or the type itself. */
    public static String mapName(Map<String, String> types, String type) {
        if (type == null) {
            return null;
        }
        if (types == null || SPECIAL_KEYS.contains(type)) {
            return type;
        }
        return types.getOrDefault(type, type);
    }

    /**
     * @param types section types, null if the section declares none
     * @param field a type name (String) or a parsed ZDL field map ({@code type}, {@code isArray},
     *              {@code validations} (map, {@code required} key present when the field is required))
     */
    public static String map(Map<String, String> types, Object field) {
        if (field == null) {
            return "";
        }
        if (!(field instanceof Map<?, ?> f)) {
            return mapName(types, field.toString());
        }
        Object type = f.get("type");
        String result = mapName(types, type == null ? "" : type.toString());
        if (types == null) {
            return result;
        }
        if (truthy(f.get("isArray"))) {
            result = types.getOrDefault(ARRAY, DEFAULT_ARRAY).replace("{{type}}", result);
        }
        if (types.containsKey(OPTIONAL) && f.get("validations") instanceof Map<?, ?> validations && !validations.containsKey("required")) {
            result = types.get(OPTIONAL).replace("{{type}}", result);
        }
        return result;
    }

    private static boolean truthy(Object value) {
        return value instanceof Boolean b ? b : value != null && "true".equals(value.toString());
    }
}
