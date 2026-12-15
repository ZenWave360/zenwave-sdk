package io.zenwave360.sdk.templating.sets;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.generators.AbstractAsyncapiGenerator;
import io.zenwave360.sdk.generators.Generator;
import io.zenwave360.sdk.plugins.templates.SampleAsyncapiTemplates;
import io.zenwave360.sdk.templating.TemplateInput;
import io.zenwave360.sdk.templating.TemplateOutput;
import io.zenwave360.sdk.zdl.GeneratedProjectFiles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Template sets of the {@link AsyncapiTemplatesKind} for a {@link TemplateSetAware} generator, through {@link MainGenerator}. */
public class AsyncapiTemplateSetTest {

    public static final String BASE_FOLDER = "io/zenwave360/sdk/templating/sets/asyncapi-base";
    static final String SET_FOLDER = "src/test/resources/template-sets/asyncapi-set";

    /** Plugin id (section key): {@code asyncapi-set-test}. */
    public static class AsyncapiSetTestPlugin extends Plugin {
        public AsyncapiSetTestPlugin() {
            withChain(AsyncapiSetTestGenerator.class);
        }
    }

    /** Like {@code AsyncAPIGenerator}: {@code templates} is a String (built-in name or class), sets are handed over. */
    public static class AsyncapiSetTestGenerator extends Generator implements TemplateSetAware<AbstractAsyncapiGenerator.Templates> {
        static AsyncapiSetTestGenerator last;
        static Map<String, String> outputs;

        public String templates = "Builtin";
        public String style = "imperative";

        private TemplateSet templateSet;
        private AbstractAsyncapiGenerator.Templates templateSetTemplates;
        private int useTemplateSetCalls;

        @Override
        public TemplatesKind<AbstractAsyncapiGenerator.Templates> templatesKind() {
            return new AsyncapiTemplatesKind(BASE_FOLDER);
        }

        @Override
        public void useTemplateSet(TemplateSet templateSet, AbstractAsyncapiGenerator.Templates templates) {
            this.templateSet = templateSet;
            this.templateSetTemplates = templates;
            useTemplateSetCalls++;
        }

        @Override
        public GeneratedProjectFiles generate(Map<String, Object> contextModel) {
            var templates = templateSetTemplates != null ? templateSetTemplates : new SampleAsyncapiTemplates(this);
            Map<String, Object> model = new HashMap<>(asConfigurationMap());
            model.put("serviceName", "Orders");
            model.put("channelName", "orders");
            List<TemplateInput> inputs = new ArrayList<>(templates.commonTemplates);
            inputs.addAll(templates.producerByServiceTemplates);
            inputs.addAll(templates.consumerByChannelTemplates);
            last = this;
            outputs = new LinkedHashMap<>();
            for (TemplateOutput output : getTemplateEngine().processTemplates(model, inputs)) {
                outputs.put(output.getTargetFile(), output.getContent());
            }
            return new GeneratedProjectFiles();
        }
    }

    @BeforeEach
    void reset() {
        AsyncapiSetTestGenerator.last = null;
        AsyncapiSetTestGenerator.outputs = null;
    }

    private static Map<String, String> generate(Plugin plugin) throws Exception {
        new MainGenerator().generate(plugin);
        return AsyncapiSetTestGenerator.outputs;
    }

    private static Plugin plugin(String templates) {
        return new AsyncapiSetTestPlugin().withOption("templates", templates);
    }

    @Test
    void sectionByPluginIdExtendsSimpleNameWithGeneratorConstructor() throws Exception {
        assertEquals(Map.of(
                "README.md", "set-readme hello reactive",
                "src/main/java/OrdersProducer.java", "set-producer Orders hello",
                "src/main/java/ordersConsumer.java", "reactive-consumer orders"),
                generate(plugin(SET_FOLDER)), "set default style bound before the base reads it; common/Removed.md removed; producer overridden");
        var generator = AsyncapiSetTestGenerator.last;
        assertEquals(1, generator.useTemplateSetCalls);
        assertEquals("reactive", generator.style);
        assertEquals(SET_FOLDER, generator.templates, "templates option bound as given");
        var templates = assertInstanceOf(SampleAsyncapiTemplates.class, generator.templateSetTemplates);
        assertEquals("Impl", templates.producerSuffix, "set option bound to the templates field");
        assertSame(templates, generator.templateSet.getTemplatesInstance());
        assertInstanceOf(AsyncapiTemplatesKind.class, generator.templateSet.getKind());
        assertEquals("hello", generator.additionalProperties.get("greeting"), "option without field: pass-through option (template model)");
        assertThrows(IllegalStateException.class, generator.templateSet::getTemplates, "not ProjectTemplates");
    }

    @Test
    void userOptionsWinOverSetDefaults() throws Exception {
        var outputs = generate(plugin(Path.of(SET_FOLDER).toAbsolutePath().toString()).withOption("style", "imperative").withOption("greeting", "hi"));
        assertEquals("imperative-consumer orders", outputs.get("src/main/java/ordersConsumer.java"));
        assertEquals("set-readme hi imperative", outputs.get("README.md"));
    }

    @Test
    void emptyBaseBySectionName() throws Exception {
        assertEquals(Map.of("COMMON.md", "shared-common imperative", "orders.md", "set-readme hello imperative"),
                generate(plugin(SET_FOLDER + "#empty-base")), "base folder templates resolve from classpath; plugin: metadata matches");
        var templates = AsyncapiSetTestGenerator.last.templateSetTemplates;
        assertEquals(AbstractAsyncapiGenerator.Templates.class, templates.getClass());
        assertEquals(BASE_FOLDER, templates.templatesFolder);
    }

    @Test
    void extendsFqClassNameByJsonPointer() throws Exception {
        assertEquals(Map.of("REMOVED.md", "removed", "src/main/java/OrdersProducer.java", "set-producer Orders hello",
                "src/main/java/ordersConsumer.java", "imperative-consumer orders"), generate(plugin(SET_FOLDER + "#/generators/fq-extends")),
                "no entries: inherited ones; set file producer/Producer.java.hbs implicitly overrides the base one, as in ProjectTemplates sets");
        assertInstanceOf(SampleAsyncapiTemplates.class, AsyncapiSetTestGenerator.last.templateSetTemplates);
    }

    @Test
    void notASetReferenceKeepsExistingBehavior() throws Exception {
        for (String templates : new String[] {"Builtin", SampleAsyncapiTemplates.class.getName()}) {
            var outputs = generate(plugin(templates));
            assertEquals("base-producer Orders", outputs.get("src/main/java/OrdersProducer.java"));
            var generator = AsyncapiSetTestGenerator.last;
            assertEquals(0, generator.useTemplateSetCalls);
            assertNull(generator.templateSet);
            assertEquals(templates, generator.templates);
        }
    }

    @Test
    void applyConfigurationReturnsTheSet() throws Exception {
        var generator = new AsyncapiSetTestGenerator();
        var set = MainGenerator.applyTemplateSetConfiguration(0, generator, plugin(SET_FOLDER));
        assertNotNull(set);
        set.getSource().close();
        assertSame(set, generator.templateSet);
        assertNull(MainGenerator.applyTemplateSetConfiguration(0, new AsyncapiSetTestGenerator(), plugin("Builtin")));
    }

    @Test
    void sectionForAnotherPlugin() {
        var e = assertThrows(TemplateSetException.class, () -> generate(plugin(SET_FOLDER + "#zdl-section")));
        assertTrue(e.getMessage().contains("is for plugin io.zenwave360.sdk.plugins.ZdlProjectPlugin"), e.getMessage());
    }

    @Test
    void extendsOfAnotherKind() {
        var e = assertThrows(TemplateSetException.class, () -> generate(plugin(SET_FOLDER + "#wrong-extends")));
        assertTrue(e.getMessage().contains("is not a " + AbstractAsyncapiGenerator.Templates.class.getName()), e.getMessage());
    }

    @Test
    void unknownSlotListsAsyncapiSlots() {
        var e = assertThrows(TemplateSetException.class, () -> generate(plugin(SET_FOLDER + "#bad-slot")));
        assertTrue(e.getMessage().contains("unknown slot 'entity' (valid: common, consumer, consumerByChannel, consumerByOperation, consumerByService, "
                + "producer, producerByChannel, producerByOperation, producerByService)"), e.getMessage());
    }

    @Test
    void invalidOptionValueFailsBeforeBinding() {
        var e = assertThrows(TemplateSetException.class, () -> generate(plugin(SET_FOLDER).withOption("style", "blocking")));
        assertTrue(e.getMessage().contains("options.style"), e.getMessage());
    }

    @Test
    void slotCatalog() {
        var kind = new AsyncapiTemplatesKind(BASE_FOLDER);
        assertEquals(Set.of("common", "producer", "producerByService", "producerByOperation", "producerByChannel", "consumer", "consumerByService",
                "consumerByOperation", "consumerByChannel"), kind.slots(kind.emptyBase(null), null).keySet());
    }

    @Test
    void loaderWithoutGeneratorInstanceUsesNewGeneratorOfClass() {
        // static checks: no running generator, the base constructor gets a new instance of the generator class
        var set = TemplateSetLoader.forSource(TemplateSetSource.folder(Path.of(SET_FOLDER)))
                .plugin(AsyncapiSetTestPlugin.class)
                .generator(AsyncapiSetTestGenerator.class)
                .kind(new AsyncapiTemplatesKind(BASE_FOLDER))
                .load();
        var templates = assertInstanceOf(SampleAsyncapiTemplates.class, set.getTemplatesInstance());
        assertEquals("consumer/imperative/Consumer.java", templates.consumerByChannelTemplates.get(0).getTemplateLocation().substring(BASE_FOLDER.length() + 1),
                "generator class defaults (set options are not bound without a running generator)");
        var e = assertThrows(TemplateSetException.class, () -> TemplateSetLoader.forSource(TemplateSetSource.folder(Path.of(SET_FOLDER)))
                .plugin(AsyncapiSetTestPlugin.class).kind(new AsyncapiTemplatesKind(BASE_FOLDER)).load());
        assertTrue(e.getMessage().contains("cannot instantiate '" + SampleAsyncapiTemplates.class.getName() + "'"), e.getMessage());
    }
}
