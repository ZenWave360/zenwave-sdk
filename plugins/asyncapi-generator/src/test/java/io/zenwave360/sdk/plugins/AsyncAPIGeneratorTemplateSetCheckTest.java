package io.zenwave360.sdk.plugins;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.ZenWaveException;
import io.zenwave360.sdk.utils.CliOutput;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TemplateSetCheck on a template set with {@code AsyncAPIGeneratorPlugin} sections: static check and snapshot tests. */
public class AsyncAPIGeneratorTemplateSetCheckTest {

    static final String SET_FOLDER = "src/test/resources/template-sets/smallrye";

    @TempDir
    Path temp;

    private final ByteArrayOutputStream captured = new ByteArrayOutputStream();

    @AfterEach
    void reset() {
        CliOutput.setStdout(null);
    }

    private String run(io.zenwave360.sdk.Plugin plugin) throws Exception {
        CliOutput.setStdout(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            new MainGenerator().generate(plugin);
        } catch (ZenWaveException e) {
            System.err.println(captured.toString(StandardCharsets.UTF_8)); // check report next to the failure
            throw e;
        } finally {
            CliOutput.setStdout(null);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    private io.zenwave360.sdk.Plugin check(String templates) {
        return new TemplateSetCheckPlugin().withOption("templates", templates);
    }

    private Path copySet() throws IOException {
        Path source = Path.of(SET_FOLDER);
        Path target = temp.resolve("smallrye");
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                Path to = target.resolve(source.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(to);
                } else {
                    Files.copy(file, to);
                }
            }
        }
        return target;
    }

    @Test
    void staticCheckOfAllSections() throws Exception {
        String output = run(check(SET_FOLDER));
        assertTrue(output.contains("section 'asyncapi-generator' (plugin AsyncAPIGeneratorPlugin)"), output);
        assertTrue(output.contains("section 'kafka-smallrye'") && output.contains("section 'palantir'"), output);
        assertTrue(output.contains("producerByService") && output.contains("smallrye/producer/Producer.java"), output);
        assertTrue(output.contains("style (enumeration, default imperative"), output);
        assertTrue(output.trim().endsWith("OK"), output);
    }

    @Test
    void staticCheckReportsUnknownSlot() throws Exception {
        Path set = copySet();
        Files.writeString(set.resolve("zenwave-templates.yml"), Files.readString(set.resolve("zenwave-templates.yml"))
                .replace("slot: producerByService", "slot: producerByServices"));
        assertThrows(ZenWaveException.class, () -> run(check(set.toString())));
        assertTrue(captured.toString(StandardCharsets.UTF_8).contains("unknown slot 'producerByServices'"), captured.toString(StandardCharsets.UTF_8));
    }

    @Test
    void snapshotTestPassesWithoutModelZdl() throws Exception {
        String output = run(check(SET_FOLDER).withOption("test", true));
        assertTrue(output.contains("basic: PASS"), output);
        assertTrue(output.trim().endsWith("OK"), output);
    }

    @Test
    void updateAndDetectChanges() throws Exception {
        Path set = copySet();
        deleteTree(set.resolve("tests/basic/expected"));
        String created = run(check(set.toString()).withOption("update", "all"));
        assertTrue(created.contains("basic: UPDATED"), created);
        assertTrue(Files.exists(set.resolve("tests/basic/expected/src/main/java/io/example/infra/events/DefaultDefaultServiceEventsProducer.java")));
        // built-in base templates embed a generation date: snapshots keep the files owned by the set
        Files.delete(set.resolve("tests/basic/expected/src/main/java/io/example/api/producer/DefaultServiceEventsProducer.java"));
        Files.delete(set.resolve("tests/basic/expected/src/test/java/io/example/api/producer/EventsProducerInMemoryContext.java"));
        captured.reset();
        assertTrue(run(check(set.toString()).withOption("test", true)).contains("basic: PASS"));

        Path producer = set.resolve("tests/basic/expected/src/main/java/io/example/infra/events/DefaultDefaultServiceEventsProducer.java");
        Files.writeString(producer, "changed");
        captured.reset();
        assertThrows(ZenWaveException.class, () -> run(check(set.toString()).withOption("test", true)));
        assertTrue(captured.toString(StandardCharsets.UTF_8).contains("different: "), captured.toString(StandardCharsets.UTF_8));
        captured.reset();
        assertTrue(run(check(set.toString()).withOption("update", "true")).contains("basic: UPDATED 1 of"));
        captured.reset();
        assertTrue(run(check(set.toString()).withOption("test", true)).contains("basic: PASS"));
    }

    private static void deleteTree(Path dir) throws IOException {
        if (Files.exists(dir)) {
            try (Stream<Path> files = Files.walk(dir)) {
                files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }
}
