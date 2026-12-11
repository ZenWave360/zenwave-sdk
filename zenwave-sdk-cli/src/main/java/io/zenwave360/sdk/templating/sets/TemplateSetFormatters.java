package io.zenwave360.sdk.templating.sets;

import java.util.List;
import java.util.Map;

import io.zenwave360.sdk.formatters.JavaFormatter;
import io.zenwave360.sdk.formatters.KotlinFormatter;
import io.zenwave360.sdk.formatters.TemplateSetJavaFormatter;
import io.zenwave360.sdk.formatters.TemplateSetKotlinFormatter;

/**
 * Applies the section {@code formatters:} (JAVA, KOTLIN: only the SDK's own formatters, by name) to the formatters of a chain.
 * Plugins whose chain has a {@link JavaFormatter}: {@code formatters.JAVA} is the default of its {@code formatter} option (an
 * explicit user option wins). {@link TemplateSetJavaFormatter}/{@link TemplateSetKotlinFormatter} only format when declared.
 */
public final class TemplateSetFormatters {

    /** Supported formats and their formatter ids. KOTLIN: ktfmt (the library behind {@link KotlinFormatter}). */
    public static final Map<String, List<String>> FORMATTERS = Map.of("JAVA", List.of("palantir", "spring", "google"), "KOTLIN", List.of("ktfmt"));

    private TemplateSetFormatters() {
    }

    /**
     * @param explicitFormatter true if the user set the {@code formatter} option in any layer
     */
    public static void apply(Object plugin, List<TemplateSet> templateSets, boolean explicitFormatter) {
        Map<String, String> declared = new java.util.LinkedHashMap<>();
        for (TemplateSet set : templateSets) {
            set.getSection().formatters.forEach(declared::putIfAbsent);
        }
        if (plugin instanceof JavaFormatter java) {
            boolean optIn = plugin instanceof TemplateSetJavaFormatter;
            String id = declared.get("JAVA");
            if (id != null && !explicitFormatter) {
                java.formatter = io.zenwave360.sdk.formatters.Formatter.Formatters.valueOf(id);
            }
            if (optIn && id == null) {
                java.skipFormatting = true;
            }
            if ((id != null && !explicitFormatter) || (optIn && id == null)) {
                java.onPropertiesSet(); // rebuild the delegate
            }
        } else if (plugin instanceof TemplateSetKotlinFormatter kotlin && !declared.containsKey("KOTLIN")) {
            kotlin.skipFormatting = true;
        }
    }
}
