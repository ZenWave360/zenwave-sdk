package io.zenwave360.sdk;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link GeneratorMojo} running {@code AsyncAPIGenerator} with a template set (folder and zip) referenced relative to the
 * project basedir (not the working directory). The mojo is configured directly (no plugin-testing harness needed offline).
 */
class GeneratorMojoTemplateSetTest {

    static final String ASYNCAPI = """
            asyncapi: 3.0.0
            info:
              title: Basic
              version: 0.0.1
            channels:
              customerEventsChannel:
                address: customer-events
                messages:
                  CustomerEventMessage:
                    $ref: '#/components/messages/CustomerEventMessage'
            operations:
              onCustomerEvent:
                action: send
                channel:
                  $ref: '#/channels/customerEventsChannel'
            components:
              messages:
                CustomerEventMessage:
                  name: CustomerEventMessage
                  payload:
                    schemaFormat: application/vnd.aai.asyncapi;version=3.0.0
                    schema:
                      $ref: '#/components/schemas/CustomerEvent'
              schemas:
                CustomerEvent:
                  type: object
                  properties:
                    id:
                      type: string
            """;

    static final String MANIFEST = """
            name: mojo-set
            generators:
              asyncapi-generator:
                templates:
                  - slot: producerByService
                    template: producer/Producer.java
                    target: "src/main/java/{{asPackageFolder producerApiPackage}}/{{producerClassName serviceName operationRoleType}}.java"
            """;

    static final String PRODUCER = """
            package {{producerApiPackage}};

            public class {{producerClassName serviceName operationRoleType}} {
                public static final String FROM = "mojo-set";
            }
            """;

    @TempDir
    Path basedir;

    @BeforeEach
    void setUp() throws IOException {
        Files.writeString(basedir.resolve("asyncapi.yml"), ASYNCAPI);
        Path set = basedir.resolve("sets/my-set");
        Files.createDirectories(set.resolve("producer"));
        Files.writeString(set.resolve("zenwave-templates.yml"), MANIFEST);
        Files.writeString(set.resolve("producer/Producer.java.hbs"), PRODUCER);
    }

    private GeneratorMojo mojo(String templates, Path target) throws Exception {
        MavenProject project = new MavenProject();
        project.setGroupId("io.example");
        project.setFile(basedir.resolve("pom.xml").toFile());
        Map<String, Object> options = new HashMap<>();
        options.put("templates", templates);
        options.put("role", "provider");
        options.put("modelPackage", "io.example.api.model");
        options.put("producerApiPackage", "io.example.api.producer");
        options.put("consumerApiPackage", "io.example.api.consumer");
        GeneratorMojo mojo = new GeneratorMojo();
        set(mojo, "project", project);
        set(mojo, "generatorName", "AsyncAPIGenerator");
        set(mojo, "inputSpec", basedir.resolve("asyncapi.yml").toString());
        set(mojo, "targetFolder", target.toFile());
        set(mojo, "configOptions", options);
        set(mojo, "skip", false);
        set(mojo, "addCompileSourceRoot", false);
        return mojo;
    }

    private static void set(Object target, String field, Object value) throws IllegalAccessException {
        FieldUtils.writeField(target, field, value, true);
    }

    private void assertGenerated(Path target) throws IOException {
        Path producer = target.resolve("src/main/java/io/example/api/producer/DefaultDefaultServiceEventsProducer.java");
        assertTrue(Files.exists(producer), "set template rendered");
        assertTrue(Files.readString(producer).contains("FROM = \"mojo-set\""));
        assertTrue(Files.exists(target.resolve("src/main/java/io/example/api/model/CustomerEvent.java")), "DTOs still generated");
    }

    @Test
    void folderSetRelativeToBasedir() throws Exception {
        assertFalse(Path.of("sets/my-set").toAbsolutePath().toFile().exists(), "working directory is not the basedir");
        Path target = basedir.resolve("target/generated");
        mojo("sets/my-set", target).execute();
        assertGenerated(target);
    }

    @Test
    void zipSetRelativeToBasedir() throws Exception {
        Path folder = basedir.resolve("sets/my-set");
        Path zip = basedir.resolve("sets/my-set.zip");
        try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream zipOut = new ZipOutputStream(out); var files = Files.walk(folder)) {
            for (Path file : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                zipOut.putNextEntry(new ZipEntry(folder.relativize(file).toString().replace(File.separatorChar, '/')));
                zipOut.write(Files.readAllBytes(file));
                zipOut.closeEntry();
            }
        }
        Path target = basedir.resolve("target/generated");
        mojo("sets/my-set.zip", target).execute();
        assertGenerated(target);
    }
}
