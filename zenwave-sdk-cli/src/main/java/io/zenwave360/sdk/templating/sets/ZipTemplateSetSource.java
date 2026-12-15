package io.zenwave360.sdk.templating.sets;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

class ZipTemplateSetSource implements TemplateSetSource {

    private final Path zipPath;
    private final ZipFile zip;
    /** "" or "topdir/" */
    private final String prefix;

    ZipTemplateSetSource(Path zipPath) throws IOException {
        this.zipPath = zipPath;
        this.zip = new ZipFile(zipPath.toFile());
        this.prefix = detectPrefix();
    }

    Path zipPath() {
        return zipPath;
    }

    private String detectPrefix() {
        if (zip.getEntry(MANIFEST_FILE) != null) {
            return "";
        }
        String found = null;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            String name = entries.nextElement().getName();
            int slash = name.indexOf('/');
            if (slash > 0 && name.equals(name.substring(0, slash + 1) + MANIFEST_FILE)) {
                if (found != null) {
                    return ""; // ambiguous: leave unstripped, manifest will be reported missing
                }
                found = name.substring(0, slash + 1);
            }
        }
        return found != null ? found : "";
    }

    @Override
    public String getDescription() {
        return zipPath + (prefix.isEmpty() ? "" : "!/" + prefix);
    }

    private ZipEntry entry(String path) {
        String p = TemplateSetSource.normalize(path);
        if (p == null) {
            return null;
        }
        ZipEntry e = zip.getEntry(prefix + p);
        return e != null && !e.isDirectory() ? e : null;
    }

    @Override
    public boolean exists(String path) {
        return entry(path) != null;
    }

    @Override
    public InputStream open(String path) throws IOException {
        ZipEntry e = entry(path);
        if (e == null) {
            throw new IOException("File not found in template set " + getDescription() + ": " + path);
        }
        return zip.getInputStream(e);
    }

    @Override
    public List<String> list(String folder) {
        String f = TemplateSetSource.normalize(folder);
        if (f == null) {
            return Collections.emptyList();
        }
        String start = prefix + (f.isEmpty() ? "" : f + "/");
        return zip.stream()
                .filter(e -> !e.isDirectory() && e.getName().startsWith(start))
                .map(e -> e.getName().substring(prefix.length()))
                .sorted()
                .toList();
    }

    @Override
    public void close() {
        try {
            zip.close();
        } catch (IOException e) {
            // ignore
        }
    }
}
