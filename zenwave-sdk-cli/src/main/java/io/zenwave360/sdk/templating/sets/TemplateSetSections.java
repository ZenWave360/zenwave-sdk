package io.zenwave360.sdk.templating.sets;

import java.util.ArrayList;
import java.util.List;

/**
 * Resolves a manifest section by name or by JSON pointer ({@code /generators/<key>}, RFC 6901).
 */
public final class TemplateSetSections {

    private static final String PREFIX = "/generators/";

    private TemplateSetSections() {
    }

    /**
     * @param selector section key, or JSON pointer starting with {@code /}
     * @throws TemplateSetException listing the available section keys if not found/invalid
     */
    public static TemplateSetManifest.Section resolve(TemplateSetManifest manifest, String source, String selector) {
        String key = selector;
        if (selector.startsWith("/")) {
            if (!selector.startsWith(PREFIX) || selector.length() == PREFIX.length() || selector.indexOf('/', PREFIX.length()) >= 0) {
                throw error(manifest, source, selector, "JSON pointer must point to a section under /generators");
            }
            key = selector.substring(PREFIX.length()).replace("~1", "/").replace("~0", "~");
        }
        TemplateSetManifest.Section section = manifest.generators.get(key);
        if (section == null) {
            throw error(manifest, source, selector, "no such section");
        }
        return section;
    }

    private static TemplateSetException error(TemplateSetManifest manifest, String source, String selector, String problem) {
        List<String> keys = new ArrayList<>(manifest.generators.keySet());
        return new TemplateSetException("template set '" + manifest.name + "' (" + source + "): section '" + selector + "': " + problem + " (available sections: " + String.join(", ", keys) + ")");
    }
}
