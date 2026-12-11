package io.zenwave360.sdk.templating.sets;

import io.zenwave360.sdk.utils.ClassLoaderUtils;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

class ClasspathTemplateSetSource implements TemplateSetSource {

    private final String dir; // no leading/trailing '/', may be empty
    private final ClassLoader classLoader;

    ClasspathTemplateSetSource(String dir) {
        String d = dir == null ? "" : dir.trim();
        if (d.startsWith("classpath:")) {
            d = d.substring("classpath:".length());
        }
        String normalized = TemplateSetSource.normalize(d.startsWith("/") ? d.substring(1) : d);
        if (normalized == null) {
            throw new IllegalArgumentException("Invalid classpath template set dir: " + dir);
        }
        this.dir = normalized;
        this.classLoader = ClassLoaderUtils.getClassLoader();
    }

    String dir() {
        return dir;
    }

    private String resourceName(String path) {
        String p = TemplateSetSource.normalize(path);
        if (p == null) {
            return null;
        }
        return dir.isEmpty() ? p : (p.isEmpty() ? dir : dir + "/" + p);
    }

    @Override
    public String getDescription() {
        return "classpath:/" + dir;
    }

    @Override
    public boolean exists(String path) {
        String name = resourceName(path);
        if (name == null || name.isEmpty()) {
            return false;
        }
        URL url = classLoader.getResource(name);
        if (url == null) {
            return false;
        }
        if ("file".equals(url.getProtocol())) {
            try {
                return Files.isRegularFile(Paths.get(url.toURI()));
            } catch (URISyntaxException e) {
                return false;
            }
        }
        return !isJarDirectory(url);
    }

    private boolean isJarDirectory(URL url) {
        try {
            URLConnection c = url.openConnection();
            c.setUseCaches(false);
            if (c instanceof JarURLConnection j) {
                try {
                    JarEntry e = j.getJarEntry();
                    return e != null && e.isDirectory();
                } finally {
                    j.getJarFile().close();
                }
            }
        } catch (IOException e) {
            // fall through
        }
        return false;
    }

    @Override
    public InputStream open(String path) throws IOException {
        String name = resourceName(path);
        URL url = name == null ? null : classLoader.getResource(name);
        if (url == null || !exists(path)) {
            throw new IOException("File not found in template set " + getDescription() + ": " + path);
        }
        URLConnection c = url.openConnection();
        c.setUseCaches(false);
        return c.getInputStream();
    }

    @Override
    public List<String> list(String folder) throws IOException {
        String sub = TemplateSetSource.normalize(folder);
        if (sub == null) {
            return Collections.emptyList();
        }
        // locate the set root through the manifest
        URL manifest = classLoader.getResource(resourceName(MANIFEST_FILE));
        if (manifest == null) {
            return Collections.emptyList();
        }
        if ("file".equals(manifest.getProtocol())) {
            try {
                Path root = Paths.get(manifest.toURI()).getParent();
                return TemplateSetSource.folder(root).list(sub);
            } catch (URISyntaxException e) {
                throw new IOException(e);
            }
        }
        if ("jar".equals(manifest.getProtocol())) {
            URLConnection c = manifest.openConnection();
            c.setUseCaches(false);
            JarFile jar = ((JarURLConnection) c).getJarFile();
            try {
                String rootPrefix = dir.isEmpty() ? "" : dir + "/";
                String start = rootPrefix + (sub.isEmpty() ? "" : sub + "/");
                List<String> result = new ArrayList<>();
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    JarEntry e = entries.nextElement();
                    if (!e.isDirectory() && e.getName().startsWith(start)) {
                        result.add(e.getName().substring(rootPrefix.length()));
                    }
                }
                Collections.sort(result);
                return result;
            } finally {
                jar.close();
            }
        }
        throw new UnsupportedOperationException("Cannot list classpath resources with protocol " + manifest.getProtocol());
    }
}
