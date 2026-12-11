package io.zenwave360.sdk.plugins;

import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.doc.DocumentedPlugin;
import io.zenwave360.sdk.templating.sets.TemplateSetCheckProcessor;

/**
 * Validates a template set and runs its snapshot tests, no compilation needed:
 * {@code zw -p TemplateSetCheck templates=./my-set [plugin=backend-application-default] [test=true] [strict=true] [update=true|all]}.
 *
 * <p>Exit codes: {@code 0} ok, {@code 1} validation errors or snapshot mismatches, {@code 2} the tool failed.
 */
@DocumentedPlugin(
        summary = "Validates a template set (manifest, templates, options) and runs its tests/<case> snapshot tests",
        mainOptions = { "templates", "plugin", "test", "strict", "update" })
public class TemplateSetCheckPlugin extends Plugin {

    public TemplateSetCheckPlugin() {
        withChain(TemplateSetCheckProcessor.class);
    }
}
