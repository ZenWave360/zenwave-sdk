package io.zenwave360.sdk.templating;

import io.zenwave360.sdk.templating.sets.TemplateSetSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HandlebarsEngineTemplateSetTest {

    private static final String BASE = "template-sets/loader-base";

    @TempDir
    Path set;

    private void write(String path, String content) throws IOException {
        Path file = set.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private String render(HandlebarsEngine engine, String location) {
        return engine.processTemplate(new HashMap<>(), new TemplateInput(location, "out")).getContent();
    }

    private HandlebarsEngine engineWithSet() throws IOException {
        write("Custom.hbs", "custom:{{> (partial \"partials/p\")}}");
        write("Other.hbs", "set-other");
        write("partials/p.hbs", "set-p");
        var engine = new HandlebarsEngine();
        engine.addTemplateSource(TemplateSetSource.folder(set), "/" + BASE + "/");
        return engine;
    }

    @Test
    void noSetBehaviorUnchanged() {
        var engine = new HandlebarsEngine();
        assertEquals("main:base-p|base-p", render(engine, BASE + "/Main"));
        assertEquals("other", render(engine, BASE + "/Other"));
        assertThrows(RuntimeException.class, () -> render(engine, "Custom"));
    }

    @Test
    void setTemplateFound() throws IOException {
        assertEquals("custom:set-p", render(engineWithSet(), "Custom"));
    }

    @Test
    void implicitOverrideByRelativePath() throws IOException {
        assertEquals("set-other", render(engineWithSet(), BASE + "/Other"));
    }

    @Test
    void exactLocationWinsOverRelativePath() throws IOException {
        var engine = engineWithSet();
        write(BASE + "/Other.hbs", "exact-other");
        assertEquals("exact-other", render(engine, BASE + "/Other"));
    }

    @Test
    void partialOverrideAndClasspathFallback() throws IOException {
        // Main only on classpath; both partial syntaxes resolve the set's partials/p
        assertEquals("main:set-p|set-p", render(engineWithSet(), BASE + "/Main"));
    }

    @Test
    void noImplicitOverrideSkipsInheritedLocations() throws IOException {
        write("Custom.hbs", "custom");
        write("Other.hbs", "set-other");
        write(BASE + "/Other.hbs", "exact-other");
        var folder = TemplateSetSource.folder(set);
        var remoteLike = new TemplateSetSource() {
            public String getDescription() { return folder.getDescription(); }
            public boolean exists(String path) { return folder.exists(path); }
            public InputStream open(String path) throws IOException { return folder.open(path); }
            public List<String> list(String f) { throw new UnsupportedOperationException(); }
            public boolean supportsImplicitOverride() { return false; }
        };
        var engine = new HandlebarsEngine();
        engine.addTemplateSource(remoteLike, BASE);
        assertEquals("other", render(engine, BASE + "/Other"));
        assertEquals("custom", render(engine, "Custom"));
    }

    @Test
    void inlineTemplatesResolveSetPartials() throws IOException {
        var engine = engineWithSet();
        write("partials/cond.hbs", "{{#if flag}}true{{/if}}");
        var model = new HashMap<String, Object>();
        model.put("flag", true);
        assertEquals("set-p", engine.processInline("{{> partials/p}}", model));
        assertEquals("true", engine.processInline("{{> partials/cond}}", model));
        assertEquals("set-p", engine.processInline("{{> partials/p.hbs}}", model));
        assertEquals("x-set-p.txt", engine.processInline("x-{{> (partial \"partials/p\")}}.txt", model));
    }
}
