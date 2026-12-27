package io.zenwave360.sdk.plugins;

import java.util.Map;

import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.doc.DocumentedOption;
import io.zenwave360.sdk.doc.DocumentedPlugin;
import io.zenwave360.sdk.generators.ZDLProjectGenerator;
import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.processors.ReferencedApisProcessor;
import io.zenwave360.sdk.processors.ZDLProcessor;
import io.zenwave360.sdk.templating.sets.TemplateSetReference;
import io.zenwave360.sdk.writers.TemplateFileWriter;

/**
 * Generic, language-neutral project generator: ZDL model plus a template set, no inherited Java/Spring templates,
 * options or formatters (formatting only if the set declares JAVA/KOTLIN formatters). Plugin id {@code zdl-project}.
 */
@DocumentedPlugin(summary = "Generates a project of any language/framework from a ZDL model and a template set",
        mainOptions = { "zdlFile", "templates", "targetFolder" },
        hiddenOptions = { "apiPackage", "consumerApiPackage", "producerApiPackage", "modelPackage" },
        description = """
Requires a template set (manifest zenwave-templates.yml) with a section for this plugin (`zdl-project`),
which decides what is generated: domain, services, web, adapters...

```
zw -p ZdlProject zdlFile=model.zdl templates=./my-set targetFolder=target/out
```

Sections without `extends` start from an empty base: only the entries (and options) of the set are generated.
Formatting is opt-in: only when the set section declares `formatters:` (`JAVA: palantir|spring|google`, `KOTLIN: ktfmt`), using the SDK
formatters (options `skipFormatting`, `haltOnFailFormatting`). Otherwise nothing is formatted: use your own tools.
                """)
public class ZdlProjectPlugin extends Plugin {

    public static final String TEMPLATES_REQUIRED = "ZdlProjectPlugin requires a template set (templates=<folder|zip|classpath:|https://>)";

    @DocumentedOption(description = "Template set (required): directory, .zip, classpath: or https:// location, optionally followed by #section (name or JSON pointer)")
    public String templates;

    public ZdlProjectPlugin() {
        super();
        withChain(ZDLParser.class, ZDLProcessor.class, ReferencedApisProcessor.class, ZDLProjectGenerator.class,
                // Z2/Z3: add the AsyncAPI / OpenAPI adapters generators here (before the writer)
                io.zenwave360.sdk.generators.AsyncApiAdaptersGenerator.class,
                io.zenwave360.sdk.generators.OpenApiAdaptersGenerator.class,
                io.zenwave360.sdk.formatters.TemplateSetJavaFormatter.class, io.zenwave360.sdk.formatters.TemplateSetKotlinFormatter.class,
                TemplateFileWriter.class);
    }

    @Override
    public <T extends Plugin> T processOptions() {
        Object value = getOptions().get("templates");
        for (String name : new String[] {getClass().getSimpleName(), getClass().getName(), ZDLProjectGenerator.class.getSimpleName(), ZDLProjectGenerator.class.getName()}) {
            if (getOptions().get(name) instanceof Map<?, ?> layer && layer.get("templates") != null) {
                value = layer.get("templates");
            }
        }
        if (!(value instanceof String string) || TemplateSetReference.parse(string, null).isEmpty()) {
            throw new IllegalArgumentException(TEMPLATES_REQUIRED + (value == null ? "" : ", got '" + value + "'"));
        }
        // propagate to every generator of the chain: a scoped templates (ZDLProjectGenerator.templates) would otherwise
        // leave the adapters generators on defaults. A more specific per-generator layer still wins.
        getOptions().put("templates", value);
        return (T) this;
    }
}
