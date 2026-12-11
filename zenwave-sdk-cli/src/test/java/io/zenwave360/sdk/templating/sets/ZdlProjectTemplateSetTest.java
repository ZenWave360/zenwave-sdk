package io.zenwave360.sdk.templating.sets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import io.zenwave360.sdk.generators.ZDLProjectGenerator;
import io.zenwave360.sdk.plugins.ZdlProjectPlugin;
import io.zenwave360.sdk.zdl.ZdlProjectTemplates;

class ZdlProjectTemplateSetTest {

    static final Path SET = Path.of("src/test/resources/template-sets/zdl-project-min").toAbsolutePath();

    @Test
    void sectionWithoutExtendsUsesZdlProjectTemplatesAndOpenApiSlots() {
        var set = TemplateSetLoader.forSource(TemplateSetSource.folder(SET)).section("openapi-ok").plugin(ZdlProjectPlugin.class)
                .generator(ZDLProjectGenerator.class).load();
        var templates = assertInstanceOf(ZdlProjectTemplates.class, set.getTemplates());
        assertEquals(1, templates.openApiByOperationTemplates.size());
        assertTrue(templates.entityTemplates.isEmpty());
    }

    @Test
    void openApiSlotRejectedUnderOtherPlugin() {
        var e = assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(TemplateSetSource.folder(SET)).section("other-plugin")
                .plugin(MainGeneratorTemplateSetTest.SetTestPlugin.class).load());
        assertTrue(e.getMessage().contains("slot 'openApiByOperation' is not rendered by set-test"), e.getMessage());
    }

    @Test
    void otherPluginsKeepProjectTemplatesDefault() {
        var set = TemplateSetLoader.forSource(TemplateSetSource.folder(SET)).section("zdl-project").load();
        assertEquals(io.zenwave360.sdk.zdl.ProjectTemplates.class, set.getTemplates().getClass());
    }
}
