package io.zenwave360.sdk.plugins;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.options.PersistenceType;
import io.zenwave360.sdk.options.ProgrammingStyle;
import io.zenwave360.sdk.testutils.MavenCompiler;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Command outcomes in the generated backend: one exception per error, {@code @throws} in the inbound port,
 * {@code noRollbackFor} from {@code @commitOn}, primitive returns, and outcomes that change no file.
 * spec:dsl-kotlin/command-outcomes#co-r8, #co-r12, #co-r13
 */
public class BackendApplicationCommandOutcomesTest {

    static final String ZDL = "io/zenwave360/sdk/resources/zdl/payments-command-outcomes.zdl";
    static final String BASE = "src/main/java/io/zenwave360/example/payments/";

    private String generate(String zdlFile, PersistenceType persistence, String name) throws Exception {
        String targetFolder = "target/zdl/command-outcomes/" + name;
        new MainGenerator().generate(new BackendApplicationDefaultPlugin()
                .withZdlFile(zdlFile)
                .withTargetFolder(targetFolder)
                .withOption("basePackage", "io.zenwave360.example.payments")
                .withOption("persistence", persistence)
                .withOption("style", ProgrammingStyle.imperative)
                .withOption("includeEmitEventsImplementation", true)
                .withOption("forceOverwrite", true)
                .withOption("haltOnFailFormatting", false));
        return targetFolder;
    }

    private static String source(String targetFolder, String file) throws IOException {
        return Files.readString(Path.of(targetFolder, file)).replaceAll("\\s+", " ");
    }

    @Test
    public void jpaGeneratesExceptionsThrowsAndNoRollbackFor() throws Exception {
        String target = generate("classpath:" + ZDL, PersistenceType.jpa, "jpa");

        String voidFailed = source(target, BASE + "core/inbound/errors/VoidFailedException.java");
        Assertions.assertTrue(voidFailed.contains("package io.zenwave360.example.payments.core.inbound.errors;"), voidFailed);
        Assertions.assertTrue(voidFailed.contains("public class VoidFailedException extends RuntimeException"), voidFailed);
        Assertions.assertTrue(voidFailed.contains("public VoidFailedException(io.zenwave360.example.payments.core.inbound.dtos.VoidFailed error)"), voidFailed);
        Assertions.assertTrue(voidFailed.contains("public VoidFailedException(io.zenwave360.example.payments.core.inbound.dtos.VoidFailed error, String message)"), voidFailed);
        Assertions.assertTrue(voidFailed.contains("public io.zenwave360.example.payments.core.inbound.dtos.VoidFailed getError()"), voidFailed);

        String notFound = source(target, BASE + "core/inbound/errors/PaymentNotFoundException.java");
        Assertions.assertTrue(notFound.contains("public PaymentNotFoundException(String message)"), notFound);
        Assertions.assertFalse(notFound.contains("getError()"), notFound);
        Assertions.assertTrue(Files.exists(Path.of(target, BASE + "core/inbound/errors/NotCancellableException.java")));
        // the output stays a plain DTO
        Assertions.assertTrue(Files.exists(Path.of(target, BASE + "core/inbound/dtos/VoidFailed.java")));

        String port = source(target, BASE + "core/inbound/PaymentService.java");
        Assertions.assertTrue(port.contains("import io.zenwave360.example.payments.core.inbound.errors.*;"), port);
        Assertions.assertTrue(port.contains("@throws VoidFailedException VoidFailed, the transaction commits"), port);
        Assertions.assertTrue(port.contains("@throws PaymentNotFoundException PaymentNotFound */ public Payment voidPayment("), port);
        Assertions.assertTrue(port.contains("@throws NotCancellableException NotCancellable"), port);
        Assertions.assertTrue(port.contains("public Long count()"), port);
        Assertions.assertTrue(port.contains("public void cancel(Long id)"), port);

        String impl = source(target, BASE + "core/application/PaymentServiceImpl.java");
        Assertions.assertTrue(impl.contains("@Transactional(noRollbackFor = {VoidFailedException.class}) public Payment voidPayment("), impl);
        Assertions.assertEquals(1, impl.split("noRollbackFor").length - 1, impl);
        // CO-Q4 (proposal): a rejected transition the ZDL does not declare still throws IllegalStateException
        String transitions = source(target, BASE + "core/domain/PaymentTransitions.java");
        Assertions.assertTrue(transitions.contains("IllegalStateException"), transitions);
        // primitive return: no entity, no mapper call
        Assertions.assertTrue(impl.contains("public Long count() { log.debug(\"Request count\"); // TODO: implement this method return null; }"), impl);

        Assertions.assertEquals(0, MavenCompiler.copyPomAndCompile("src/test/resources/jpa-pom.xml", target));
    }

    @Test
    public void mongodbGeneratesNoRollbackForAndCompiles() throws Exception {
        String target = generate("classpath:" + ZDL, PersistenceType.mongodb, "mongodb");
        String impl = source(target, BASE + "core/application/PaymentServiceImpl.java");
        Assertions.assertTrue(impl.contains("@Transactional(noRollbackFor = {VoidFailedException.class}) public Payment voidPayment("), impl);
        Assertions.assertTrue(Files.exists(Path.of(target, BASE + "core/inbound/errors/VoidFailedException.java")));
        Assertions.assertEquals(0, MavenCompiler.copyPomAndCompile("src/test/resources/mongodb-pom.xml", target));
    }

    /** spec:dsl-kotlin/command-outcomes#co-r8: removing every @success/@failure changes no generated file. */
    @Test
    public void outcomesChangeNoGeneratedFile() throws Exception {
        Path withoutOutcomes = Path.of("target/zdl/command-outcomes/payments-without-outcomes.zdl");
        String zdl = classpathText(ZDL);
        String stripped = zdl.replaceAll("(?m)^\\s*@(success|failure)\\(.*\\)\\s*$\\R", "");
        Assertions.assertNotEquals(zdl, stripped);
        Assertions.assertFalse(stripped.contains("@success(") || stripped.contains("@failure("));
        Files.createDirectories(withoutOutcomes.getParent());
        Files.writeString(withoutOutcomes, stripped);

        for (PersistenceType persistence : PersistenceType.values()) {
            var with = files(generate("classpath:" + ZDL, persistence, "with-outcomes-" + persistence));
            var without = files(generate(withoutOutcomes.toString(), persistence, "without-outcomes-" + persistence));
            Assertions.assertEquals(with.keySet(), without.keySet());
            for (var file : with.keySet()) {
                Assertions.assertEquals(with.get(file), without.get(file), persistence + " " + file);
            }
        }
    }

    private static String classpathText(String resource) throws IOException {
        try (InputStream in = BackendApplicationCommandOutcomesTest.class.getClassLoader().getResourceAsStream(resource)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static Map<String, String> files(String folder) throws IOException {
        var root = Path.of(folder);
        var files = new TreeMap<String, String>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) {
                files.put(root.relativize(path).toString().replace('\\', '/'), Files.readString(path));
            }
        }
        return files;
    }
}
