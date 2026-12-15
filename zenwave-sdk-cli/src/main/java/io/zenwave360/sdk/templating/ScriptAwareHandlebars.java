package io.zenwave360.sdk.templating;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import com.github.jknack.handlebars.Handlebars;
import com.github.jknack.handlebars.Helper;
import com.github.jknack.handlebars.Template;
import com.github.jknack.handlebars.io.StringTemplateSource;
import com.github.jknack.handlebars.io.TemplateSource;

/**
 * {@link Handlebars} running inline {@code {{{{js}}}}...{{{{/js}}}}} blocks: when a template (or partial) with blocks is
 * compiled, its JS functions are evaluated in their own scope of the shared {@link ScriptHelperEngine} and visible as helpers to that compile only
 * (handlebars.java binds helpers at compile time), winning over registered helpers of the same name.
 */
class ScriptAwareHandlebars extends Handlebars {

    /** Helpers of the inline blocks of the template being compiled; empty otherwise. */
    private Map<String, Helper<?>> localHelpers = Map.of();
    private ScriptHelperEngine scripts;

    @Override
    public Template compile(TemplateSource source, String startDelimiter, String endDelimiter) throws IOException {
        String content = source.content(getCharset());
        if (!ScriptHelperEngine.hasInlineScript(content)) {
            return super.compile(source, startDelimiter, endDelimiter);
        }
        ScriptHelperEngine.InlineTemplate inline = ScriptHelperEngine.extractInline(source.filename(), content);
        // all blocks of a template share one scope: merge them, keeping template line numbers
        StringBuilder merged = new StringBuilder();
        for (ScriptHelperEngine.Script script : inline.scripts()) {
            String text = script.source();
            int skip = (int) merged.chars().filter(c -> c == '\n').count();
            merged.append(text, Math.min(skip, leadingNewlines(text)), text.length());
        }
        Map<String, Helper<?>> helpers = new LinkedHashMap<>(localHelpers);
        helpers.putAll(scripts().inlineHelpers(new ScriptHelperEngine.Script(source.filename(), merged.toString())));
        Map<String, Helper<?>> previous = localHelpers;
        localHelpers = helpers;
        try {
            return super.compile(new StringTemplateSource(source.filename(), inline.template()), startDelimiter, endDelimiter);
        } finally {
            localHelpers = previous;
        }
    }

    private static int leadingNewlines(String text) {
        int n = 0;
        while (n < text.length() && text.charAt(n) == '\n') {
            n++;
        }
        return n;
    }

    /** The engine of the template set {@code helpers:} (globals visible to inline blocks); created empty on first use. */
    private ScriptHelperEngine scripts() {
        if (scripts == null) {
            scripts = ScriptHelperEngine.load(java.util.List.of());
        }
        return scripts;
    }

    /** Engine whose globals (template set helpers) inline blocks can call. */
    void setScripts(ScriptHelperEngine scripts) {
        this.scripts = scripts;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <C> Helper<C> helper(String name) {
        Helper<?> local = localHelpers.get(name);
        return local != null ? (Helper<C>) local : super.helper(name);
    }
}
