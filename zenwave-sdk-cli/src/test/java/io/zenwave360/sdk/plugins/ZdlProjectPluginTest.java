package io.zenwave360.sdk.plugins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.templating.sets.TemplateSetLoader;

class ZdlProjectPluginTest {

    static final String SET = "src/test/resources/template-sets/zdl-project-min";

    @TempDir
    Path out;

    private Plugin plugin() {
        return new ZdlProjectPlugin().withZdlFile(SET + "/model.zdl").withTargetFolder(out.toString());
    }

    private String read(String file) throws Exception {
        return Files.readString(out.resolve(file));
    }

    @Test
    void pluginIdResolution() throws Exception {
        assertEquals("zdl-project", TemplateSetLoader.pluginId(ZdlProjectPlugin.class));
        assertInstanceOf(ZdlProjectPlugin.class, Plugin.of("zdl-project"));
        assertInstanceOf(ZdlProjectPlugin.class, Plugin.of("ZdlProject"));
    }

    @Test
    void generatesFromMinimalSet() throws Exception {
        new MainGenerator().generate(plugin().withOption("templates", SET).withOption("prefix", "x"));
        assertEquals("entity Customer x", read("entities/Customer.txt"));
        assertEquals("service CustomerService x", read("services/CustomerService.txt"));
        assertEquals("input CustomerInput", read("inputs/CustomerInput.txt"));
        assertEquals("output CustomerSummary", read("outputs/CustomerSummary.txt"));
        assertEquals("enum CustomerStatus", read("enums/CustomerStatus.txt"));
    }

    @Test
    void optionDefault() throws Exception {
        new MainGenerator().generate(plugin().withOption("templates", SET));
        assertEquals("entity Customer p", read("entities/Customer.txt"));
    }

    @Test
    void templatesRequired() {
        var e = assertThrows(IllegalArgumentException.class, () -> new MainGenerator().generate(plugin()));
        assertTrue(e.getMessage().contains("ZdlProjectPlugin requires a template set (templates=<folder|zip|classpath:|https://>)"), e.getMessage());
    }

    @Test
    void javaTemplatesRejected() {
        for (String value : new String[] {"new io.zenwave360.sdk.zdl.ProjectTemplates()", "io.zenwave360.sdk.zdl.ProjectTemplates"}) {
            var e = assertThrows(IllegalArgumentException.class, () -> new MainGenerator().generate(plugin().withOption("templates", value)));
            assertTrue(e.getMessage().contains("ZdlProjectPlugin requires a template set"), e.getMessage());
        }
    }

    @Test
    void scopedTemplatesReachAdaptersGenerators() throws Exception {
        String asyncSet = "src/test/resources/template-sets/zdl-project-asyncapi";
        new MainGenerator().generate(new ZdlProjectPlugin().withZdlFile(asyncSet + "/model.zdl").withTargetFolder(out.toString())
                .withOption("ZDLProjectGenerator.templates", asyncSet));
        assertTrue(Files.exists(out.resolve("adapters/customer/Mappings.txt")), "asyncapi adapter slots rendered");
        assertTrue(Files.exists(out.resolve("adapters/customer/CreateCustomerChannelConsumerService.txt")));
    }

    @Test
    void scopedTemplatesReachOpenApiAdaptersGenerator() throws Exception {
        String openSet = "src/test/resources/template-sets/zdl-project-openapi";
        new MainGenerator().generate(new ZdlProjectPlugin().withZdlFile(openSet + "/model.zdl").withTargetFolder(out.toString())
                .withOption("ZDLProjectGenerator.templates", openSet));
        assertTrue(Files.exists(out.resolve("api/DefaultOpenAPI.txt")), "openapi adapter slots rendered");
    }
}
