package io.zenwave360.sdk.templating.sets;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import io.zenwave360.sdk.templating.TemplateInput;

/**
 * Kind of templates class a template set section builds: base type, {@code extends} lookup packages, empty base, base
 * instantiation, base templates folder and slot catalog (public {@code List<TemplateInput> xxxTemplates} fields = slot
 * {@code xxx}, minus excluded slots). Built in kinds: {@link #PROJECT_TEMPLATES} ({@code ProjectTemplates}, the default of
 * {@link TemplateSetLoader}) and {@link AsyncapiTemplatesKind} ({@code AbstractAsyncapiGenerator.Templates}).
 */
public interface TemplatesKind<T> {

    /** {@code ProjectTemplates} (ZDL project generators): the default kind. */
    TemplatesKind<io.zenwave360.sdk.zdl.ProjectTemplates> PROJECT_TEMPLATES = new ProjectTemplatesKind();

    String SLOT_SUFFIX = "Templates";

    /** Required base type: {@code extends} classes must be assignable to it. */
    Class<T> baseType();

    /** Packages tried, in order, for simple {@code extends} class names (FQ names are tried last). */
    List<String> extendsPackages();

    /** Base when the section has no {@code extends}. */
    T emptyBase(Class<?> pluginClass);

    /** Base used to keep validating slots/entries when the {@code extends} base cannot be instantiated. */
    default T fallbackBase(Class<?> pluginClass) {
        return emptyBase(pluginClass);
    }

    /**
     * Instantiates an {@code extends} class. {@code generator} supplies the running generator (or a new instance of the
     * generator class when there is none, e.g. static checks; null if neither), for constructors taking it.
     */
    default T instantiate(Class<? extends T> type, Supplier<Object> generator) throws ReflectiveOperationException {
        return type.getDeclaredConstructor().newInstance();
    }

    /** Base templates folder (raw, as declared by the templates instance), null if none. */
    String templatesFolder(T templates);

    /** True if the public {@code List<TemplateInput>} field is a slot of this kind for the running plugin. */
    default boolean isSlot(Field field, Class<?> pluginClass) {
        return true;
    }

    /** Problem for an entry in a slot that is not in the catalog. */
    default String unknownSlotProblem(String slot, Class<?> pluginClass) {
        return "unknown slot '" + slot + "'";
    }

    /** True if its generators read a ZDL: entries may have {@code forEach} (spec:flows/template-sets#ts-r6). */
    default boolean supportsForEach() {
        return true;
    }

    /** Model keys that only {@code slot} has, which the element of a {@code forEach} cannot hide. */
    default List<String> slotKeys(String slot) {
        return List.of();
    }

    /** Exposes a declared set option without a templates/generator field (e.g. in the template model); no-op by default. */
    default void addOption(T templates, String name, Object value) {
    }

    /** Called once the set is built (e.g. registers it as helper/customizer on the templates); no-op by default. */
    default void attach(T templates, TemplateSet set) {
    }

    /** Slot catalog of {@code templates} for the running plugin (null: any). */
    default Map<String, List<TemplateInput>> slots(T templates, Class<?> pluginClass) {
        return slotCatalog(templates, field -> isSlot(field, pluginClass));
    }

    /** Every public non-static {@code List<TemplateInput> xxxTemplates} field accepted by {@code filter} is slot {@code xxx}. */
    @SuppressWarnings("unchecked")
    static Map<String, List<TemplateInput>> slotCatalog(Object templates, java.util.function.Predicate<Field> filter) {
        Map<String, List<TemplateInput>> slots = new LinkedHashMap<>();
        for (Field field : templates.getClass().getFields()) {
            String name = field.getName();
            if (Modifier.isStatic(field.getModifiers()) || !List.class.isAssignableFrom(field.getType())
                    || !name.endsWith(SLOT_SUFFIX) || name.length() == SLOT_SUFFIX.length() || !isListOfTemplateInput(field.getGenericType())
                    || !filter.test(field)) {
                continue;
            }
            try {
                List<TemplateInput> list = (List<TemplateInput>) field.get(templates);
                if (list != null) {
                    slots.put(name.substring(0, name.length() - SLOT_SUFFIX.length()), list);
                }
            } catch (IllegalAccessException e) {
                // not a slot
            }
        }
        return slots;
    }

    private static boolean isListOfTemplateInput(Type type) {
        return type instanceof ParameterizedType p && p.getActualTypeArguments().length == 1 && p.getActualTypeArguments()[0] == TemplateInput.class;
    }

    /**
     * Instantiates {@code type} with the most specific public one-argument constructor accepting the generator (e.g.
     * {@code SpringKafkaTemplates(AsyncAPIGenerator)}), else its no-arg constructor.
     */
    static <T> T newInstance(Class<? extends T> type, Supplier<Object> generator) throws ReflectiveOperationException {
        Constructor<?> best = null;
        Object instance = null;
        boolean takesArgument = false;
        for (Constructor<?> constructor : type.getConstructors()) {
            if (constructor.getParameterCount() != 1) {
                continue;
            }
            if (!takesArgument) {
                takesArgument = true;
                instance = generator != null ? generator.get() : null;
            }
            Class<?> parameter = constructor.getParameterTypes()[0];
            if (instance != null && parameter.isInstance(instance) && (best == null || best.getParameterTypes()[0].isAssignableFrom(parameter))) {
                best = constructor;
            }
        }
        if (best != null) {
            return type.cast(best.newInstance(instance));
        }
        try {
            return type.getDeclaredConstructor().newInstance();
        } catch (NoSuchMethodException e) {
            throw new NoSuchMethodException(takesArgument ? "no no-arg constructor and no one-argument constructor accepting the generator ("
                    + (instance != null ? instance.getClass().getName() : "none available") + ")" : "no no-arg constructor");
        }
    }
}
