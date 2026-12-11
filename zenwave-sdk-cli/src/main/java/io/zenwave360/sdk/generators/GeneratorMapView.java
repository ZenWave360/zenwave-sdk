package io.zenwave360.sdk.generators;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.reflect.FieldUtils;

/**
 * Read-only map view of a generator instance, exposed to templates as {@code generator} (e.g. {@code {{generator.idJavaType}}}).
 * <p>
 * Keys: public non-static fields, plus no-arg public getters {@code getX}/{@code isX} (for boolean) exposed as {@code x}.
 * Fields win over getters with the same key. Values are evaluated lazily on access; any exception yields {@code null}.
 */
public final class GeneratorMapView extends AbstractMap<String, Object> {

    @FunctionalInterface
    private interface Accessor {
        Object read() throws Exception;
    }

    private final Map<String, Accessor> accessors = new LinkedHashMap<>();

    public GeneratorMapView(Object generator) {
        if (generator == null) {
            return;
        }
        for (Field field : FieldUtils.getAllFields(generator.getClass())) {
            if (Modifier.isPublic(field.getModifiers()) && !Modifier.isStatic(field.getModifiers())
                    && !field.isSynthetic() && !field.getName().startsWith("this$")) {
                field.trySetAccessible();
                accessors.putIfAbsent(field.getName(), () -> field.get(generator));
            }
        }
        for (Method method : generator.getClass().getMethods()) {
            if (Modifier.isStatic(method.getModifiers()) || method.getParameterCount() != 0 || method.getReturnType() == void.class) {
                continue;
            }
            String name = method.getName();
            String property;
            if (name.startsWith("get") && name.length() > 3 && !"getClass".equals(name)) {
                property = decapitalize(name.substring(3));
            } else if (name.startsWith("is") && name.length() > 2 && (method.getReturnType() == boolean.class || method.getReturnType() == Boolean.class)) {
                property = decapitalize(name.substring(2));
            } else {
                continue;
            }
            method.trySetAccessible();
            accessors.putIfAbsent(property, () -> method.invoke(generator));
        }
    }

    private static String decapitalize(String name) {
        return Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    private Object read(String key) {
        Accessor accessor = accessors.get(key);
        if (accessor == null) {
            return null;
        }
        try {
            return accessor.read();
        } catch (Exception | LinkageError e) {
            return null;
        }
    }

    @Override
    public Object get(Object key) {
        return key instanceof String name ? read(name) : null;
    }

    @Override
    public boolean containsKey(Object key) {
        return accessors.containsKey(key);
    }

    @Override
    public int size() {
        return accessors.size();
    }

    @Override
    public Set<Entry<String, Object>> entrySet() {
        return Collections.unmodifiableSet(new AbstractSet<>() {
            @Override
            public Iterator<Entry<String, Object>> iterator() {
                Iterator<String> keys = accessors.keySet().iterator();
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        return keys.hasNext();
                    }

                    @Override
                    public Entry<String, Object> next() {
                        String key = keys.next();
                        return new SimpleImmutableEntry<>(key, read(key));
                    }
                };
            }

            @Override
            public int size() {
                return accessors.size();
            }
        });
    }
}
