package io.zenwave360.sdk.plugins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.Plugin;
import io.zenwave360.sdk.templating.sets.TemplateSetException;
import io.zenwave360.sdk.templating.sets.TemplateSetManifestParser;

/** Section {@code formatters:} (JAVA, KOTLIN) for the zdl-project plugin. */
class ZdlProjectFormattersTest {

    static final String MODEL = "src/test/resources/template-sets/zdl-project-min/model.zdl";

    @TempDir
    Path set;
    @TempDir
    Path out;

    private void set(String formatters) throws Exception {
        Files.createDirectories(set.resolve("templates"));
        Files.writeString(set.resolve("templates/entity.java.hbs"), "public class {{entity.name}}{\nint x;\n}\n");
        Files.writeString(set.resolve("templates/entity.kt.hbs"), "class {{entity.name}}(val x:Int,val y:String)\n");
        Files.writeString(set.resolve("zenwave-templates.yml"), "name: fmt\ngenerators:\n  zdl-project:\n" + formatters.indent(4) + """
                    templates:
                      - { slot: entity, template: templates/entity.java, target: "j/{{entity.name}}.java" }
                      - { slot: entity, template: templates/entity.kt, target: "k/{{entity.name}}.kt" }
                      - { slot: entity, template: templates/entity.java, target: "n/{{entity.name}}.txt" }
                """);
    }

    private Plugin plugin() {
        return new ZdlProjectPlugin().withZdlFile(MODEL).withTargetFolder(out.toString()).withOption("templates", set.toString());
    }

    private String read(String file) throws Exception {
        return Files.readString(out.resolve(file)).replace("\r\n", "\n");
    }

    @Test
    void noFormattersNoFormatting() throws Exception {
        set("");
        new MainGenerator().generate(plugin());
        assertEquals("public class Customer{\nint x;\n}\n", read("j/Customer.java"));
        assertEquals("class Customer(val x:Int,val y:String)\n", read("k/Customer.kt"));
    }

    @Test
    void javaOnly() throws Exception {
        set("formatters:\n  JAVA: palantir\n");
        new MainGenerator().generate(plugin());
        assertEquals("public class Customer {\n    int x;\n}\n", read("j/Customer.java"));
        assertEquals("class Customer(val x:Int,val y:String)\n", read("k/Customer.kt"), "kotlin not declared");
    }

    @Test
    void javaSpringAndKotlin() throws Exception {
        set("formatters:\n  JAVA: spring\n  KOTLIN: ktfmt\n");
        new MainGenerator().generate(plugin());
        assertEquals("public class Customer {\n\n\tint x;\n\n}\n", read("j/Customer.java"));
        assertEquals("class Customer(val x: Int, val y: String)\n", read("k/Customer.kt"));
    }

    @Test
    void explicitFormatterOptionWins() throws Exception {
        set("formatters:\n  JAVA: spring\n");
        new MainGenerator().generate(plugin().withOption("formatter", "palantir"));
        assertEquals("public class Customer {\n    int x;\n}\n", read("j/Customer.java"));
    }

    @Test
    void skipFormattingHonoured() throws Exception {
        set("formatters:\n  JAVA: palantir\n  KOTLIN: ktfmt\n");
        new MainGenerator().generate(plugin().withOption("skipFormatting", true));
        assertEquals("public class Customer{\nint x;\n}\n", read("j/Customer.java"));
        assertEquals("class Customer(val x:Int,val y:String)\n", read("k/Customer.kt"));
    }

    @Test
    void otherFormatsUntouched() throws Exception {
        set("formatters:\n  JAVA: palantir\n");
        new MainGenerator().generate(plugin());
        assertEquals("public class Customer{\nint x;\n}\n", read("n/Customer.txt"));
    }

    private static String parseError(String formatters) {
        return assertThrows(TemplateSetException.class, () -> TemplateSetManifestParser.parse(
                "name: t\ngenerators:\n  s:\n" + formatters.indent(4), "src", "2.12.0")).getMessage();
    }

    @Test
    void validation() {
        assertTrue(parseError("formatters:\n  TYPESCRIPT: prettier\n").contains("generators.s.formatters.TYPESCRIPT: unsupported format (valid: "));
        assertTrue(parseError("formatters:\n  JAVA: prettier\n").contains("generators.s.formatters.JAVA: unknown formatter 'prettier' for JAVA (valid: palantir, spring, google)"));
        assertTrue(parseError("formatters:\n  KOTLIN: palantir\n").contains("generators.s.formatters.KOTLIN: unknown formatter"));
        assertTrue(parseError("formatters:\n  JAVA: [a]\n").contains("generators.s.formatters.JAVA: unknown formatter"));
        assertTrue(parseError("formatters: [a]\n").contains("generators.s.formatters: must be a mapping"));
        var ok = TemplateSetManifestParser.parse("name: t\ngenerators:\n  s:\n    formatters:\n      JAVA: google\n      KOTLIN: ktfmt\n", "src", "2.12.0");
        assertEquals("google", ok.generators.get("s").formatters.get("JAVA"));
        assertEquals("ktfmt", ok.generators.get("s").formatters.get("KOTLIN"));
    }
}
