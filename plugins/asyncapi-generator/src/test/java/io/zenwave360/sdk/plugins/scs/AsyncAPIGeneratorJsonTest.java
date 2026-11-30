package io.zenwave360.sdk.plugins.scs;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.options.ProgrammingStyle;
import io.zenwave360.sdk.options.asyncapi.AsyncapiRoleType;
import io.zenwave360.sdk.plugins.AsyncAPIGeneratorPlugin;
import nl.altindag.log.LogCaptor;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

public class AsyncAPIGeneratorJsonTest {

    private static LogCaptor logCaptor = LogCaptor.forRoot();

    @BeforeAll
    public static void setupLogCaptor() {
        logCaptor = LogCaptor.forRoot();
    }

    @AfterEach
    public void clearLogs() {
        logCaptor.clearLogs();
    }

    @AfterAll
    public static void tearDown() {
        logCaptor.close();
    }

    @Test
    public void test_generate_asyncapi_json_from_classpath() throws Exception {
        String targetFolder = "target/out/asyncapi_json_from_classpath";
        Plugin plugin = new AsyncAPIGeneratorPlugin()
                .withApiFile("classpath:asyncapi-v3.yml")
                .withTargetFolder(targetFolder)
                .withOption("modelPackage", "io.example.api.model")
                .withOption("producerApiPackage", "io.example.api.producer")
                .withOption("consumerApiPackage", "io.example.api.consumer")
                .withOption("role", AsyncapiRoleType.provider)
                .withOption("style", ProgrammingStyle.imperative)
                .withOption("skipFormatting", false);

        new MainGenerator().generate(plugin);

        Assertions.assertTrue(new File(targetFolder + "/src/main/java/io/example/api/model/CustomerEvent.java").exists());
        String producerInterface = Files.readString(Path.of(targetFolder, "src/main/java/io/example/api/producer/DefaultServiceEventsProducer.java"));
        Assertions.assertTrue(producerInterface.contains("import java.time.Instant;"));
        Assertions.assertTrue(producerInterface.contains("import java.time.LocalDate;"));
    }

    @Test
    public void test_generate_asyncapi_json_from_file() throws Exception {
        String targetFolder = "target/out/asyncapi_json_from_file";
        Plugin plugin = new AsyncAPIGeneratorPlugin()
                .withApiFile("src/test/resources/asyncapi-v3.yml")
                .withTargetFolder(targetFolder)
                .withOption("modelPackage", "io.example.api.model")
                .withOption("producerApiPackage", "io.example.api.producer")
                .withOption("consumerApiPackage", "io.example.api.consumer")
                .withOption("role", AsyncapiRoleType.provider)
                .withOption("style", ProgrammingStyle.imperative)
                .withOption("skipFormatting", false);

        new MainGenerator().generate(plugin);

        Assertions.assertTrue(new File(targetFolder + "/src/main/java/io/example/api/model/CustomerEvent.java").exists());
    }

    @Test
    public void test_generate_asyncapi_v2_json_from_file() throws Exception {
        String targetFolder = "target/out/asyncapi_v2_json_from_file";
        Plugin plugin = new AsyncAPIGeneratorPlugin()
                .withApiFile("src/test/resources/asyncapi-v2.yml")
                .withTargetFolder(targetFolder)
                .withOption("templates", "SpringKafka")
                .withOption("modelPackage", "io.example.api.model")
                .withOption("producerApiPackage", "io.example.api.producer")
                .withOption("consumerApiPackage", "io.example.api.consumer")
                .withOption("role", AsyncapiRoleType.provider)
                .withOption("style", ProgrammingStyle.imperative)
                .withOption("skipFormatting", false);

        new MainGenerator().generate(plugin);

        Assertions.assertTrue(new File(targetFolder + "/src/main/java/io/example/api/model/CustomerEvent.java").exists());
    }

    @Test
    public void test_generate_asyncapi_v2_json_from_file_client() throws Exception {
        String targetFolder = "target/out/asyncapi_v2_json_from_file";
        Plugin plugin = new AsyncAPIGeneratorPlugin()
                .withApiFile("src/test/resources/asyncapi-v2.yml")
                .withTargetFolder(targetFolder)
                .withOption("templates", "SpringKafka")
                .withOption("modelPackage", "io.example.api.model")
                .withOption("producerApiPackage", "io.example.api.producer")
                .withOption("consumerApiPackage", "io.example.api.consumer")
                .withOption("role", AsyncapiRoleType.client)
                .withOption("style", ProgrammingStyle.imperative)
                .withOption("skipFormatting", false);

        new MainGenerator().generate(plugin);

        Assertions.assertTrue(new File(targetFolder + "/src/main/java/io/example/api/model/CustomerEvent.java").exists());
    }

    @Test
    public void test_generate_asyncapi_json_from_http() throws Exception {
        String targetFolder = "target/out/asyncapi_json_from_http";
        String baseUrl = "https://raw.githubusercontent.com/ZenWave360/zenwave-sdk/refs/heads/develop/plugins/asyncapi-generator/src/test/resources/";
        Plugin plugin = new AsyncAPIGeneratorPlugin()
                .withApiFile(baseUrl + "asyncapi-v3.yml")
                .withTargetFolder(targetFolder)
                 .withOption("modelPackage", "io.example.api.model")
                .withOption("producerApiPackage", "io.example.api.producer")
                .withOption("consumerApiPackage", "io.example.api.consumer")
                .withOption("role", AsyncapiRoleType.provider)
                .withOption("style", ProgrammingStyle.imperative)
                .withOption("skipFormatting", false);

        new MainGenerator().generate(plugin);

        Assertions.assertTrue(new File(targetFolder + "/src/main/java/io/example/api/model/CustomerEvent.java").exists());
    }

    @ParameterizedTest
    @ValueSource(strings = {"SpringCloudStream", "SpringKafka"})
    public void test_generate_modulith_outbox_producer_null_safe_headers(String templates) throws Exception {
        String targetFolder = "target/out/asyncapi_modulith_outbox_" + templates;
        Plugin plugin = new AsyncAPIGeneratorPlugin()
                .withApiFile("classpath:asyncapi-v3.yml")
                .withTargetFolder(targetFolder)
                .withOption("templates", templates)
                .withOption("transactionalOutbox", "modulith")
                .withOption("modelPackage", "io.example.api.model")
                .withOption("producerApiPackage", "io.example.api.producer")
                .withOption("consumerApiPackage", "io.example.api.consumer")
                .withOption("role", AsyncapiRoleType.provider)
                .withOption("style", ProgrammingStyle.imperative)
                .withOption("skipFormatting", false);

        new MainGenerator().generate(plugin);

        String producer = Files.readString(Path.of(targetFolder, "src/main/java/io/example/api/producer/DefaultDefaultServiceEventsProducer.java"));
        Assertions.assertTrue(producer.contains("applicationEventPublisher.publishEvent(message)"));
        // headers may be null (1-arg default method in the producer interface): never dereference nor mutate the caller's map
        Assertions.assertFalse(producer.replace("_headers.put(", "").contains("headers.put(\"spring"), "producer must not call put on (possibly null) caller headers");
        Assertions.assertTrue(producer.contains("_headers.putAll(headers)"));
        Assertions.assertTrue(producer.contains("_headers.put(\"spring.cloud.stream.sendto.destination\""));
        Assertions.assertTrue(producer.contains("new MessageHeaders(_headers)"));
    }
}
