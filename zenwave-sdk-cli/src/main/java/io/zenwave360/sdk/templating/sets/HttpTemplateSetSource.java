package io.zenwave360.sdk.templating.sets;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.zenwave360.jsonrefparser.AuthenticationValue;
import io.zenwave360.sdk.parsers.SpecResourceLoader;

/**
 * Template set served over HTTP: the manifest URL's directory is the set root and every file is fetched relative to it
 * (via {@link SpecResourceLoader}, with the plugin {@code authentication}). Cannot list folders, so there is no implicit
 * override of inherited templates. Results (including 404s) are cached for the run; bodies are cached on disk under
 * {@code ~/.zenwave/cache/template-sets/<sha256(base URL)>/[auth-<sha256(authentication values)>/]} ({@code ZENWAVE_CACHE_DIR}
 * overrides the cache dir) and
 * revalidated with {@code ETag}/{@code Last-Modified} on every run.
 */
class HttpTemplateSetSource implements TemplateSetSource {

    private static final Logger log = LoggerFactory.getLogger(HttpTemplateSetSource.class);

    static final String OFFLINE_OPTION = "templatesOffline";
    static final String REFRESH_OPTION = "templatesRefresh";
    static final String ALLOW_INSECURE_OPTION = "allowInsecureTemplates";
    static final String CACHE_DIR_ENV = "ZENWAVE_CACHE_DIR";
    private static final int MAX_PARALLEL_FETCHES = 8;

    /** Tests only: cache dir used instead of {@code ZENWAVE_CACHE_DIR} / {@code ~/.zenwave/cache}. */
    static volatile Path cacheDirOverride;

    /** A fetched file: body, or absent (404) when null; {@code error} if the fetch failed. */
    private record Fetched(byte[] body, IOException error) {}

    private final URI manifest;
    private final URI base;
    /** Set-relative path of the manifest (last segment of the manifest URL, usually {@code zenwave-templates.yml}). */
    private final String manifestPath;
    private final List<AuthenticationValue> authentication;
    private final SpecResourceLoader loader;
    private final boolean offline;
    private final boolean refresh;
    private final Path cacheDir;
    private final Map<String, Fetched> fetched = new ConcurrentHashMap<>();

    HttpTemplateSetSource(String url, List<AuthenticationValue> authentication, boolean offline, boolean refresh, boolean allowInsecure, Path cacheRoot) {
        String shown = SpecResourceLoader.redactUserInfo(url); // never echo credentials
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (URISyntaxException e) {
            throw new TemplateSetException("templates '" + shown + "': invalid URL: " + SpecResourceLoader.redactUserInfo(e.getMessage()));
        }
        if (uri.getRawUserInfo() != null) {
            throw new TemplateSetException("templates '" + shown + "': credentials in the URL (user-info) are not supported; use authentication (header or query)");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !(scheme.equals("http") && allowInsecure)) {
            throw new TemplateSetException("templates '" + shown + "': " + (scheme.equals("http")
                    ? "insecure http:// template sets require " + ALLOW_INSECURE_OPTION + "=true"
                    : "remote template sets must use https://"));
        }
        if (uri.getHost() == null || uri.getRawPath() == null) {
            throw new TemplateSetException("templates '" + shown + "': invalid URL");
        }
        String path = uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        if (path.endsWith("/")) {
            path = path + MANIFEST_FILE;
        }
        this.manifest = URI.create(scheme + "://" + uri.getRawAuthority() + path); // no query/fragment: the fragment is never sent
        this.base = manifest.resolve(".");
        this.manifestPath = base.relativize(manifest).getPath();
        if (manifestPath.isEmpty() || resolve(manifestPath) == null) {
            throw new TemplateSetException("templates '" + shown + "': invalid manifest URL");
        }
        this.authentication = authentication;
        this.loader = new SpecResourceLoader().withAuthentication(authentication);
        this.offline = offline;
        this.refresh = refresh;
        this.cacheDir = cacheRoot == null ? null : cacheRoot.resolve("template-sets").resolve(sha256(base.toString()));
    }

    /** From the {@code templates} location and plugin options ({@code templatesOffline}, {@code templatesRefresh}, {@code allowInsecureTemplates}). */
    static HttpTemplateSetSource of(String url, List<AuthenticationValue> authentication, Map<String, ?> options) {
        Map<String, ?> o = options == null ? Map.of() : options;
        return new HttpTemplateSetSource(url, authentication == null ? List.of() : authentication,
                isTrue(o.get(OFFLINE_OPTION)), isTrue(o.get(REFRESH_OPTION)), isTrue(o.get(ALLOW_INSECURE_OPTION)), defaultCacheRoot());
    }

    private static boolean isTrue(Object value) {
        return value != null && Boolean.parseBoolean(String.valueOf(value).trim());
    }

    static Path defaultCacheRoot() {
        if (cacheDirOverride != null) {
            return cacheDirOverride;
        }
        String env = System.getenv(CACHE_DIR_ENV);
        return env != null && !env.isBlank() ? Path.of(env) : Path.of(System.getProperty("user.home"), ".zenwave", "cache");
    }

    @Override
    public String getDescription() {
        return manifest.toString();
    }

    @Override
    public String readManifest() throws IOException {
        return new String(content(manifestPath), StandardCharsets.UTF_8);
    }

    /** False only if the server answered 404/410 (or, offline, the file is not cached); failed fetches surface on {@link #open}. */
    @Override
    public boolean exists(String path) {
        String p = TemplateSetSource.normalize(path);
        if (p == null || p.isEmpty() || resolve(p) == null) {
            return false;
        }
        Fetched f = fetch(p);
        return f.error != null || f.body != null;
    }

    @Override
    public InputStream open(String path) throws IOException {
        return new ByteArrayInputStream(content(path));
    }

    @Override
    public List<String> list(String folder) {
        throw new UnsupportedOperationException("remote template set " + getDescription() + " cannot list folders");
    }

    @Override
    public boolean supportsImplicitOverride() {
        return false;
    }

    @Override
    public boolean isFetched(String path) {
        String p = TemplateSetSource.normalize(path);
        Fetched f = p == null ? null : fetched.get(p);
        return f != null && f.body != null;
    }

    /** Fetches files in parallel (bounded); results are kept for {@link #exists}/{@link #open}. */
    @Override
    public void prefetch(Collection<String> paths) {
        List<String> pending = new ArrayList<>();
        for (String path : new LinkedHashSet<>(paths)) {
            String p = TemplateSetSource.normalize(path);
            if (p != null && !p.isEmpty() && !p.contains("{{") && resolve(p) != null && !fetched.containsKey(p)) {
                pending.add(p);
            }
        }
        if (pending.size() < 2) {
            pending.forEach(this::fetch);
            return;
        }
        ExecutorService executor = Executors.newFixedThreadPool(Math.min(MAX_PARALLEL_FETCHES, pending.size()));
        try {
            List<Future<Fetched>> futures = new ArrayList<>();
            pending.forEach(p -> futures.add(executor.submit(() -> fetch(p))));
            for (Future<Fetched> future : futures) {
                future.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause()); // fetch records IOExceptions, so only unexpected errors get here
        } finally {
            executor.shutdownNow();
        }
    }

    private byte[] content(String path) throws IOException {
        String p = TemplateSetSource.normalize(path);
        URI uri = p == null || p.isEmpty() ? null : resolve(p);
        if (uri == null) {
            throw new IOException("Invalid path in remote template set " + getDescription() + ": '" + path + "' (must be relative and stay under " + base + ")");
        }
        Fetched f = fetch(p);
        if (f.error != null) {
            throw f.error;
        }
        if (f.body == null) {
            throw new FileNotFoundException(uri + (offline ? " (not cached, " + OFFLINE_OPTION + "=true)" : " (404)"));
        }
        return f.body;
    }

    /** File URL under the base, or null if the path is absolute, has a scheme or escapes the base. */
    URI resolve(String normalizedPath) {
        if (normalizedPath.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")) {
            return null;
        }
        try {
            URI uri = base.resolve(new URI(null, null, normalizedPath, null));
            return uri.toString().startsWith(base.toString()) && uri.getQuery() == null && uri.getFragment() == null ? uri : null;
        } catch (URISyntaxException | IllegalArgumentException e) {
            return null;
        }
    }

    private Fetched fetch(String path) {
        Fetched f = fetched.get(path);
        if (f == null) {
            f = doFetch(path);
            Fetched previous = fetched.putIfAbsent(path, f);
            f = previous != null ? previous : f;
        }
        return f;
    }

    private Fetched doFetch(String path) {
        URI uri = resolve(path);
        Cached cached = refresh ? null : readCache(path);
        if (offline) {
            return new Fetched(cached != null ? cached.body : null, null);
        }
        try {
            log.debug("Fetching template set file {}", uri);
            var response = loader.loadRemote(uri, cached != null ? cached.etag : null, cached != null ? cached.lastModified : null);
            if (response.status() == HttpURLConnection.HTTP_NOT_MODIFIED) {
                if (cached == null) {
                    return new Fetched(null, new IOException("HTTP 304 without cached copy loading " + uri));
                }
                return new Fetched(cached.body, null);
            }
            if (response.status() == HttpURLConnection.HTTP_NOT_FOUND) {
                return new Fetched(null, null);
            }
            writeCache(path, response);
            return new Fetched(response.body(), null);
        } catch (IOException e) { // already sanitized by the loader: no credentials in messages or causes
            String message = e.getMessage() != null && e.getMessage().contains(uri.toString()) ? e.getMessage() : e + " loading " + uri;
            return new Fetched(null, new IOException(loader.redact(message), e));
        }
    }

    private record Cached(byte[] body, String etag, String lastModified) {}

    /**
     * Cache dir of a file: partitioned by the authentication values sent for its URL (a sha256 of their type, name and
     * value, never the values themselves), so identities with different access never share cached content.
     */
    private Path cacheDir(String path) {
        URI uri = resolve(path);
        List<String> identity = new ArrayList<>();
        for (AuthenticationValue authValue : authentication) {
            try {
                if (uri != null && authValue.matches(uri.toURL())) {
                    identity.add(authValue.getType() + "\u0000" + authValue.getKey() + "\u0000" + authValue.getValue());
                }
            } catch (java.net.MalformedURLException | IllegalArgumentException e) {
                // not sent either
            }
        }
        if (identity.isEmpty()) {
            return cacheDir;
        }
        Collections.sort(identity);
        return cacheDir.resolve("auth-" + sha256(String.join("\n", identity)));
    }

    private Path cacheFile(String path) {
        return cacheDir(path).resolve("files").resolve(path);
    }

    private Path metaFile(String path) {
        return cacheDir(path).resolve("meta").resolve(path + ".properties");
    }

    private Cached readCache(String path) {
        if (cacheDir == null) {
            return null;
        }
        try {
            if (!Files.isRegularFile(cacheFile(path))) {
                return null;
            }
            Properties meta = new Properties();
            if (Files.isRegularFile(metaFile(path))) {
                try (Reader reader = Files.newBufferedReader(metaFile(path), StandardCharsets.UTF_8)) {
                    meta.load(reader);
                }
            }
            return new Cached(Files.readAllBytes(cacheFile(path)), meta.getProperty("etag"), meta.getProperty("lastModified"));
        } catch (IOException | InvalidPathException e) {
            log.debug("Ignoring unreadable template set cache entry {}: {}", cacheFile(path), e.toString());
            return null;
        }
    }

    private void writeCache(String path, SpecResourceLoader.RemoteResource response) {
        if (cacheDir == null) {
            return;
        }
        try {
            Properties meta = new Properties();
            if (response.etag() != null) {
                meta.setProperty("etag", response.etag());
            }
            if (response.lastModified() != null) {
                meta.setProperty("lastModified", response.lastModified());
            }
            Path metaTmp = tempFile(metaFile(path));
            try (Writer writer = Files.newBufferedWriter(metaTmp, StandardCharsets.UTF_8)) {
                meta.store(writer, null);
            }
            Path bodyTmp = tempFile(cacheFile(path));
            Files.write(bodyTmp, response.body());
            move(bodyTmp, cacheFile(path));
            move(metaTmp, metaFile(path));
        } catch (IOException | UncheckedIOException | InvalidPathException e) {
            log.warn("Cannot write template set cache {}: {}", cacheDir, e.toString());
        }
    }

    private static Path tempFile(Path target) throws IOException {
        Files.createDirectories(target.getParent());
        return Files.createTempFile(target.getParent(), target.getFileName().toString(), ".tmp");
    }

    private static void move(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
