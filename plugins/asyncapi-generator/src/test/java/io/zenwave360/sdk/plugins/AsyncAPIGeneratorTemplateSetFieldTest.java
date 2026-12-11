package io.zenwave360.sdk.plugins;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.plugins.templates.FieldTestTemplates;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Declared set options with a field in the templates class: resolved value (set default, user value wins) reaches the field. */
public class AsyncAPIGeneratorTemplateSetFieldTest {

    @TempDir
    Path tmp;

    @BeforeEach
    void reset() {
        FieldTestTemplates.observedFlavor = null;
    }

    private Plugin plugin() throws Exception {
        Path set = tmp.resolve("set");
        Files.createDirectories(set);
        Files.writeString(set.resolve("zenwave-templates.yml"), """
                name: field-test
                generators:
                  asyncapi-generator:
                    extends: FieldTestTemplates
                    options:
                      flavor: { type: string, default: set-default }
                    templates: []
                """);
        return new AsyncAPIGeneratorPlugin()
                .withApiFile("classpath:asyncapi-v3.yml")
                .withTargetFolder(tmp.resolve("out").toString())
                .withOption("templates", set.toString())
                .withOption("modelPackage", "io.example.api.model")
                .withOption("producerApiPackage", "io.example.api.producer")
                .withOption("consumerApiPackage", "io.example.api.consumer");
    }

    @Test
    void setDefaultReachesTemplatesField() throws Exception {
        new MainGenerator().generate(plugin());
        assertEquals("set-default", FieldTestTemplates.observedFlavor);
    }

    @Test
    void userValueWins() throws Exception {
        new MainGenerator().generate(plugin().withOption("flavor", "from-user"));
        assertEquals("from-user", FieldTestTemplates.observedFlavor);
    }
}
