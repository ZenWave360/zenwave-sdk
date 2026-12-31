package io.zenwave360.sdk.plugins;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

class MinimalUpdateTest {

    @TempDir
    Path project;

    private final FileTime baseline = FileTime.fromMillis(1_000_000_000_000L);

    private Path api;
    private Path order;
    private Path receipt;

    @BeforeEach
    void setUp() throws Exception {
        api = Files.writeString(project.resolve("asyncapi.yml"), """
                asyncapi: '2.6.0'
                info: {title: Orders, version: '1.0'}
                channels:
                  orders:
                    publish:
                      operationId: placeOrder
                      message:
                        name: Order
                        payload:
                          type: object
                          properties:
                            id: {type: string}
                    subscribe:
                      operationId: receiveReceipt
                      message:
                        name: Receipt
                        schemaFormat: 'application/schema+json;version=draft-07'
                        payload:
                          $ref: 'receipt.json'
                """);
        Files.writeString(project.resolve("receipt.json"), """
                {"javaType":"example.Receipt","type":"object","properties":{"id":{"type":"string"}}}
                """);

        order = project.resolve("src/main/java/example/Order.java");
        receipt = project.resolve("src/main/java/example/Receipt.java");
    }

    @Test
    void should_preserve_unchanged_native_and_external_models() throws Exception {
        generate();
        byte[] orderBytes = Files.readAllBytes(order);
        byte[] receiptBytes = Files.readAllBytes(receipt);
        Files.setLastModifiedTime(order, baseline);
        Files.setLastModifiedTime(receipt, baseline);

        generate();

        Assertions.assertArrayEquals(orderBytes, Files.readAllBytes(order));
        Assertions.assertArrayEquals(receiptBytes, Files.readAllBytes(receipt));
        Assertions.assertEquals(baseline, Files.getLastModifiedTime(order), "Order.java");
        Assertions.assertEquals(baseline, Files.getLastModifiedTime(receipt), "Receipt.java");
    }

    @Test
    void should_update_only_the_changed_schema() throws Exception {
        generate();
        Path sibling = Files.writeString(order.resolveSibling("Other.java"), "class Other {}");
        Files.setLastModifiedTime(order, baseline);
        long size = Files.size(receipt);
        Path schema = project.resolve("receipt.json");
        Files.writeString(schema, Files.readString(schema).replace("id", "no"));

        generate();

        Assertions.assertEquals(size, Files.size(receipt));
        Assertions.assertTrue(Files.readString(receipt).contains("String no"));
        Assertions.assertEquals(baseline, Files.getLastModifiedTime(order));
        Assertions.assertEquals("class Other {}", Files.readString(sibling));
    }

    @Test
    void should_replace_existing_models_when_atomic_moves_are_unsupported() throws Exception {
        generate();
        Files.writeString(order, "outdated");

        try (MockedStatic<Files> ignored = failAtomicMoves(new AtomicMoveNotSupportedException(null, null, "Atomic moves unavailable"))) {
            generate();
        }

        Assertions.assertTrue(Files.readString(order).contains("class Order"));
    }

    @Test
    void should_propagate_access_errors_without_retrying_a_regular_move() throws Exception {
        generate();
        Files.writeString(order, "outdated");
        AccessDeniedException failure = new AccessDeniedException(order.toString());

        try (MockedStatic<Files> ignored = failAtomicMoves(failure)) {
            RuntimeException error = Assertions.assertThrows(RuntimeException.class, this::generate);
            Assertions.assertSame(failure, error.getCause());
        }

        Assertions.assertEquals("outdated", Files.readString(order));
    }

    @Test
    void should_rewrite_identical_files_by_default() throws Exception {
        new MainGenerator().generate(plugin());
        Files.setLastModifiedTime(order, baseline);
        Files.setLastModifiedTime(receipt, baseline);

        new MainGenerator().generate(plugin());

        Assertions.assertNotEquals(baseline, Files.getLastModifiedTime(order));
        Assertions.assertNotEquals(baseline, Files.getLastModifiedTime(receipt));
    }

    @Test
    void should_respect_configured_encoding() throws Exception {
        new MainGenerator().generate(plugin().withOption("minimalUpdate", "true")
                .withOption("jsonschema2pojo.outputEncoding", "UTF-16"));

        Assertions.assertTrue(Files.readString(order, StandardCharsets.UTF_16).contains("class Order"));
        Assertions.assertTrue(Files.readString(receipt, StandardCharsets.UTF_16).contains("class Receipt"));
    }

    @Test
    void should_reject_conflicting_cleanup_before_writing_models() {
        Plugin plugin = plugin().withOption("minimalUpdate", "true").withOption("jsonschema2pojo.removeOldOutput", "true");
        IllegalArgumentException error = Assertions.assertThrows(IllegalArgumentException.class, () -> new MainGenerator().generate(plugin));
        Assertions.assertTrue(error.getMessage().contains("removeOldOutput"));
        Assertions.assertFalse(Files.exists(order));
        Assertions.assertFalse(Files.exists(receipt));
    }

    @Test
    void should_leave_existing_models_untouched_when_the_second_schema_fails() throws Exception {
        generate();
        Set<Path> before = projectDirectories();
        byte[] original = Files.readAllBytes(order);
        Files.setLastModifiedTime(order, baseline);
        Files.writeString(api, Files.readString(api)
                .replace("id: {type: string}", "name: {type: string}")
                .replace("$ref: 'receipt.json'", "type: object"));

        RuntimeException error = Assertions.assertThrows(RuntimeException.class, this::generate);

        Assertions.assertTrue(error.getMessage().contains("External JSON Schema root has no original reference"), error::toString);
        Assertions.assertArrayEquals(original, Files.readAllBytes(order));
        Assertions.assertEquals(baseline, Files.getLastModifiedTime(order));
        Assertions.assertEquals(before, projectDirectories());
    }

    @Test
    void should_preserve_generation_error_when_cleanup_also_fails() throws Exception {
        Files.writeString(api, Files.readString(api).replace("$ref: 'receipt.json'", "type: object"));
        IOException cleanupFailure = new IOException("cleanup failed");

        try (MockedStatic<FileUtils> fileUtils = Mockito.mockStatic(FileUtils.class, Mockito.CALLS_REAL_METHODS)) {
            fileUtils.when(() -> FileUtils.deleteDirectory(Mockito.any(File.class))).thenThrow(cleanupFailure);
            RuntimeException error = Assertions.assertThrows(RuntimeException.class, this::generate);

            Assertions.assertTrue(error.getCause().getMessage().contains("External JSON Schema root has no original reference"));
            Assertions.assertArrayEquals(new Throwable[]{cleanupFailure}, error.getCause().getSuppressed());
        }
    }

    @Test
    void should_preserve_directory_blocking_an_output_file() throws Exception {
        Files.createDirectories(order);
        Set<Path> before = projectDirectories();
        RuntimeException error = Assertions.assertThrows(RuntimeException.class, this::generate);
        Assertions.assertTrue(error.getMessage().contains("Order.java"));
        Assertions.assertTrue(Files.isDirectory(order));
        Assertions.assertEquals(before, projectDirectories());
    }

    private MockedStatic<Files> failAtomicMoves(IOException failure) {
        return Mockito.mockStatic(Files.class, invocation -> {
            if (invocation.getMethod().getName().equals("move") && Arrays.asList(invocation.getArguments()).contains(StandardCopyOption.ATOMIC_MOVE)) {
                throw failure;
            }
            return invocation.callRealMethod();
        });
    }

    private Set<Path> projectDirectories() throws IOException {
        try (Stream<Path> paths = Files.walk(project)) {
            return paths.filter(Files::isDirectory).collect(Collectors.toSet());
        }
    }

    private void generate() throws Exception {
        new MainGenerator().generate(plugin().withOption("minimalUpdate", "true"));
    }

    private Plugin plugin() {
        return new AsyncApiJsonSchema2PojoPlugin()
                .withApiFile(api.toUri().toString())
                .withTargetFolder(project.toString())
                .withOption("modelPackage", "example");
    }
}
