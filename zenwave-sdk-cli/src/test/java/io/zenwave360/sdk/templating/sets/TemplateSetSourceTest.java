package io.zenwave360.sdk.templating.sets;

import io.zenwave360.sdk.utils.ClassLoaderUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateSetSourceTest {

    @TempDir
    Path tmp;

    private static final List<String> TESTS = List.of("tests/basic/expected/A.java", "tests/basic/model.zdl");

    private Map<String, String> files() {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("zenwave-templates.yml", "name: sample");
        files.put("templates/a.hbs", "hello");
        files.put("tests/basic/model.zdl", "entity A {}");
        files.put("tests/basic/expected/A.java", "class A {}");
        return files;
    }

    private void zip(Path zip, String prefix, Map<String, String> files) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (var e : files.entrySet()) {
                out.putNextEntry(new ZipEntry(prefix + e.getKey()));
                out.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
    }

    private void assertSource(TemplateSetSource source) throws IOException {
        assertEquals("name: sample", source.readManifest().trim());
        assertTrue(source.exists("templates/a.hbs"));
        assertTrue(source.exists("./templates/../templates/a.hbs"));
        assertFalse(source.exists("templates/missing.hbs"));
        assertFalse(source.exists("templates"), "directories are not files");
        assertFalse(source.exists("../zenwave-templates.yml"));
        assertFalse(source.exists("/templates/a.hbs"));
        try (InputStream in = source.open("templates/a.hbs")) {
            assertEquals("hello", new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertThrows(IOException.class, () -> source.open("nope.txt"));
        assertEquals(TESTS, source.listTests());
        assertEquals(List.of("tests/basic/expected/A.java"), source.list("tests/basic/expected"));
        assertTrue(source.list("nothing").isEmpty());
        assertFalse(source.getDescription().isBlank());
    }

    @Test
    void folderSource() throws IOException {
        Path dir = tmp.resolve("set");
        for (var e : files().entrySet()) {
            Path f = dir.resolve(e.getKey());
            Files.createDirectories(f.getParent());
            Files.writeString(f, e.getValue());
        }
        try (TemplateSetSource source = TemplateSetSource.folder(dir)) {
            assertSource(source);
        }
    }

    @Test
    void zipSourceManifestAtRoot() throws IOException {
        Path zip = tmp.resolve("root.zip");
        zip(zip, "", files());
        try (TemplateSetSource source = TemplateSetSource.zip(zip)) {
            assertSource(source);
        }
    }

    @Test
    void zipSourceSingleTopLevelDirIsStripped() throws IOException {
        Path zip = tmp.resolve("top.zip");
        zip(zip, "my-set-1.0/", files());
        try (TemplateSetSource source = TemplateSetSource.zip(zip)) {
            assertSource(source);
            assertTrue(source.getDescription().contains("my-set-1.0/"));
        }
    }

    @Test
    void zipSourceMissingFileIsUncheckedError() {
        assertThrows(java.io.UncheckedIOException.class, () -> TemplateSetSource.zip(tmp.resolve("nope.zip")));
    }

    @Test
    void classpathSourceFromFolder() throws IOException {
        try (TemplateSetSource source = TemplateSetSource.classpath("classpath:/template-sets/cp-sample")) {
            assertEquals("name: cp-sample", source.readManifest().trim());
            assertTrue(source.exists("templates/a.hbs"));
            assertFalse(source.exists("templates"));
            assertFalse(source.exists("missing.hbs"));
            assertEquals(List.of("tests/basic/model.zdl"), source.listTests());
            assertEquals("classpath:/template-sets/cp-sample", source.getDescription());
        }
    }

    @Test
    void classpathSourceFromJar() throws Exception {
        Path jar = tmp.resolve("sets.jar");
        zip(jar, "my/sets/quarkus/", files());
        try (URLClassLoader cl = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null)) {
            ClassLoaderUtils.withProjectClassLoader(cl, () -> {
                try (TemplateSetSource source = TemplateSetSource.classpath("my/sets/quarkus")) {
                    assertSource(source);
                }
                return null;
            });
        }
    }
}
