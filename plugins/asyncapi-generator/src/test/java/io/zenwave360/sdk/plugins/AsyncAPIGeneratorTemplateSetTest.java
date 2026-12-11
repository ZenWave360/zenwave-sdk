package io.zenwave360.sdk.plugins;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.plugins.templates.ClassNameTestTemplates;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Template sets ({@code templates} option) applied to {@link AsyncAPIGeneratorPlugin}: SmallRye-like fixture set. */
public class AsyncAPIGeneratorTemplateSetTest {

    static final String SET_FOLDER = "src/test/resources/template-sets/smallrye";

    @TempDir
    Path target;

    private Plugin plugin(String templates, String role) {
        return new AsyncAPIGeneratorPlugin()
                .withApiFile("classpath:asyncapi-v3.yml")
                .withTargetFolder(target.toString())
                .withOption("templates", templates)
                .withOption("role", role)
                .withOption("modelPackage", "io.example.api.model")
                .withOption("producerApiPackage", "io.example.api.producer")
                .withOption("consumerApiPackage", "io.example.api.consumer");
    }

    private String read(String file) throws IOException {
        return Files.readString(target.resolve(file));
    }

    private boolean exists(String file) {
        return Files.exists(target.resolve(file));
    }

    private void assertSmallRye(String implPackageFolder, String style) throws IOException {
        // empty base: AsyncAPIHandlebarsHelpers registered (producerInterfaceName, consumerName...), shared/ from classpath
        assertTrue(read("src/main/java/io/example/api/producer/DefaultServiceCommandsProducer.java").contains("interface DefaultServiceCommandsProducer"));
        String producer = read("src/main/java/" + implPackageFolder + "/DefaultDefaultServiceCommandsProducer.java");
        assertTrue(producer.contains("@jakarta.enterprise.context.ApplicationScoped"), producer);
        assertTrue(producer.contains("public static final String STYLE = \"" + style + "\";"), "formatter ran: " + producer);
        assertTrue(exists("src/test/java/io/example/api/producer/EventsProducerInMemoryContext.java"));
        assertFalse(exists("src/test/java/io/example/api/producer/InMemoryDefaultServiceCommandsProducer.java"), "not in the set");
        String consumer = read("src/main/java/io/example/api/consumer/CustomerEventsChannelConsumer.java");
        assertTrue(consumer.contains("STYLE = \"smallrye-" + style + "\""), consumer);
        String service = read("src/main/java/io/example/api/consumer/ICustomerEventsChannelConsumerService.java");
        assertEquals("reactive".equals(style), service.contains("STYLE = \"reactive\""), service);
        assertTrue(exists("src/main/java/io/example/api/model/CustomerEvent.java"), "jsonschema2pojo DTOs still generated");
    }

    @Test
    void folderSet() throws Exception {
        new MainGenerator().generate(plugin(SET_FOLDER, "client").withOption("producerImplementationPackage", "io.example.infra.events"));
        assertSmallRye("io/example/infra/events", "imperative");
        assertTrue(read("src/main/java/io/example/infra/events/DefaultDefaultServiceCommandsProducer.java").contains("package io.example.infra.events;"),
                "set option without generator field reaches the model");
    }

    @Test
    void folderSetUserStyleAndDefaultImplementationPackage() throws Exception {
        new MainGenerator().generate(plugin(Path.of(SET_FOLDER).toAbsolutePath().toString(), "client").withOption("style", "reactive"));
        assertSmallRye("io/example/api/producer", "reactive");
    }

    @Test
    void zipSet() throws Exception {
        Path zip = Files.createTempFile("smallrye", ".zip");
        try {
            zip(Path.of(SET_FOLDER), zip);
            new MainGenerator().generate(plugin(zip.toString(), "client"));
            assertSmallRye("io/example/api/producer", "imperative");
        } finally {
            Files.delete(zip); // fails on Windows if the set source was left open
        }
    }

    @Test
    void classpathSet() throws Exception {
        new MainGenerator().generate(plugin("classpath:template-sets/smallrye", "client"));
        assertSmallRye("io/example/api/producer", "imperative");
    }

    @Test
    void sectionExtendingBuiltinWithAvro() throws Exception {
        new MainGenerator().generate(new AsyncAPIGeneratorPlugin()
                .withApiFile("classpath:asyncapi-avro/asyncapi.yml")
                .withTargetFolder(target.toString())
                .withOption("templates", SET_FOLDER + "#kafka-smallrye")
                .withOption("avroCompilerProperties.imports", "classpath:asyncapi-avro/avro")
                .withOption("producerApiPackage", "io.example.api.producer")
                .withOption("producerImplementationPackage", "io.example.infra")
                .withOption("role", "provider"));
        assertTrue(exists("src/main/java/io/example/api/avro/CustomerEvent.java"), "avro DTOs still generated");
        assertTrue(exists("src/main/java/io/example/api/producer/CustomerEventsProducer.java"), "inherited from SpringKafkaTemplates");
        assertTrue(exists("src/test/java/io/example/api/producer/InMemoryCustomerEventsProducer.java"), "inherited from SpringKafkaTemplates");
        assertFalse(exists("src/main/java/io/example/api/producer/DefaultCustomerEventsProducer.java"), "kafka producer removed");
        assertTrue(read("src/main/java/io/example/infra/DefaultCustomerEventsProducer.java").contains("@jakarta.enterprise.context.ApplicationScoped"));
    }

    @Test
    void classNameTemplatesStillWork() throws Exception {
        new MainGenerator().generate(plugin(ClassNameTestTemplates.class.getName(), "client"));
        assertTrue(exists("src/main/java/io/example/api/producer/DefaultDefaultServiceCommandsProducer.java"));
        assertFalse(exists("src/main/java/io/example/api/consumer/CustomerEventsChannelConsumer.java"));
    }

    // spring (AsyncAPIGeneratorPlugin default) indents with tabs, palantir with 4 spaces
    private static final String PRODUCER = "src/main/java/io/example/api/producer/DefaultServiceCommandsProducer.java";

    @Test
    void setFormattersJavaIsDefaultOfFormatterOption() throws Exception {
        new MainGenerator().generate(plugin(SET_FOLDER + "#palantir", "client"));
        assertTrue(read(PRODUCER).contains("\n    "), read(PRODUCER));
        assertFalse(read(PRODUCER).contains("\n\t"), read(PRODUCER));
    }

    @Test
    void explicitFormatterOptionWinsOverSetFormatters() throws Exception {
        new MainGenerator().generate(plugin(SET_FOLDER + "#palantir", "client").withOption("formatter", "spring"));
        assertTrue(read(PRODUCER).contains("\n\t"), read(PRODUCER));
    }

    @Test
    void noSetKeepsSpringFormatter() throws Exception {
        new MainGenerator().generate(plugin("SpringKafka", "client"));
        assertTrue(read(PRODUCER).contains("\n\t"), read(PRODUCER));
    }

    @Test
    void builtInNamesWinOverFolderWithSameName() throws Exception {
        // a working-dir folder named like a built-in must not be read as a template set (design A.1.1)
        for (String builtIn : new String[] { "SpringKafka", "SpringCloudStream" }) {
            Path folder = Path.of(builtIn);
            assertFalse(Files.exists(folder), "test needs a free cwd name: " + folder.toAbsolutePath());
            Files.createDirectories(folder);
            try {
                Files.writeString(folder.resolve("zenwave-templates.yml"), "name: shadow\ngenerators:\n  asyncapi-generator:\n    templates: []\n");
                new MainGenerator().generate(plugin(builtIn, "client"));
                assertTrue(exists(PRODUCER), "built-in " + builtIn + " used, not the (empty) folder set");
            } finally {
                try (Stream<Path> files = Files.walk(folder)) {
                    files.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
                }
            }
        }
    }

    static void zip(Path folder, Path zip) throws IOException {
        try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream zipOut = new ZipOutputStream(out); Stream<Path> files = Files.walk(folder)) {
            for (Path file : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                zipOut.putNextEntry(new ZipEntry(folder.relativize(file).toString().replace(java.io.File.separatorChar, '/')));
                zipOut.write(Files.readAllBytes(file));
                zipOut.closeEntry();
            }
        }
    }
}
