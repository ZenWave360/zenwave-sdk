package io.zenwave360.sdk.templating.sets;

/**
 * Generator whose {@code templates} option is not a {@code ProjectTemplates} field (e.g. a {@code String} naming built-in
 * templates or a class) but may denote a template set. When the {@code templates} option is a template set reference
 * ({@link TemplateSetReference#parse}), {@code MainGenerator}:
 * <ol>
 *   <li>loads the set section for the running plugin as {@link #templatesKind()};</li>
 *   <li>before instantiating the section base, binds the options (plus the set's resolved option values) to the generator
 *       and calls {@code onPropertiesSet}, so bases constructed with the generator (e.g. {@code SpringKafkaTemplates(AsyncAPIGenerator)})
 *       see the final options; options without a generator field land in its pass-through {@code additionalProperties};</li>
 *   <li>registers the set (template source, {@code skip*} and {@code mapType} helpers) on the generator's engine;</li>
 *   <li>hands the built templates over with {@link #useTemplateSet}.</li>
 * </ol>
 * Otherwise nothing changes: options are bound as for any plugin and {@code useTemplateSet} is not called.
 * The set source is closed by the caller of {@code MainGenerator} once generation ends.
 */
public interface TemplateSetAware<T> {

    /** Kind of templates built from a set for this generator. */
    TemplatesKind<T> templatesKind();

    /**
     * Whether a {@code templates} value names built-in templates of the generator (e.g. {@code SpringKafka}). Built-ins win:
     * such a value is never parsed as a template set reference, even if a folder or file with that name exists.
     */
    default boolean isBuiltInTemplates(String value) {
        return false;
    }

    /** Receives the templates built from the set (the section {@code extends} base with its slots changed) and the set. */
    void useTemplateSet(TemplateSet templateSet, T templates);
}
