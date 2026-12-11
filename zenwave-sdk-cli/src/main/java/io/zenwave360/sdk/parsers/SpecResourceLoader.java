package io.zenwave360.sdk.parsers;

import io.zenwave360.sdk.utils.ClassLoaderUtils;
import static io.zenwave360.jsonrefparser.$RefParserOptions.OnCircular.SKIP;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import io.zenwave360.jsonrefparser.$RefParser;
import io.zenwave360.jsonrefparser.$RefParserOptions;
import io.zenwave360.jsonrefparser.$RefParserOptions.OnMissing;
import io.zenwave360.jsonrefparser.AuthenticationValue;
import org.apache.commons.lang3.Strings;

/**
 * Loads and parses specification resources while preserving their URI as the base
 * for relative references.
 */
public class SpecResourceLoader {

    private List<AuthenticationValue> authentication = List.of();

    public SpecResourceLoader withAuthentication(List<AuthenticationValue> authentication) {
        this.authentication = authentication != null ? authentication : List.of();
        return this;
    }

    public Model parse(String resource) throws IOException {
        return parse(toUri(resource));
    }

    public Model parse(URI resource) throws IOException {
        URI normalizedResource = normalizeBaseUri(resource);
        $RefParser parser = new $RefParser(normalizedResource)
                .withResourceClassLoader(ClassLoaderUtils.getProjectClassLoader())
                .withAuthenticationValues(authentication)
                .withOptions(new $RefParserOptions().withOnCircular(SKIP).withOnMissing(OnMissing.SKIP));
        return new Model(resource, parser.parse().dereference().mergeAllOf().getRefs());
    }

    public String load(String resource) throws IOException {
        return load(toUri(resource));
    }

    public String load(URI resource) throws IOException {
        URI normalizedResource = normalizeBaseUri(resource);
        if ("classpath".equalsIgnoreCase(normalizedResource.getScheme())) {
            String resourcePath = getClasspathResourcePath(normalizedResource);
            try (InputStream inputStream = ClassLoaderUtils.getClassLoader().getResourceAsStream(resourcePath)) {
                if (inputStream == null) {
                    throw new IOException("InputStream not found for " + resource);
                }
                return readString(inputStream);
            }
        }
        if (isHttp(normalizedResource)) {
            return loadRemote(normalizedResource);
        }
        return Files.readString(Path.of(normalizedResource), StandardCharsets.UTF_8);
    }

    /** Resolve a resource reference relative to the document that declares it. */
    public URI resolve(String resource, URI declaringDocument) {
        URI resourceUri = rawUri(resource);
        if (resourceUri.isAbsolute() || declaringDocument == null || isWindowsAbsolutePath(resource)) {
            return toUri(resource);
        }
        return normalizeBaseUri(declaringDocument).resolve(resourceUri).normalize();
    }

    public URI toUri(String resource) {
        if (resource == null) {
            throw new IllegalArgumentException("Resource must not be null");
        }
        if (resource.startsWith("classpath:")) {
            return normalizeBaseUri(URI.create(resource));
        }
        if (resource.startsWith("http://") || resource.startsWith("https://") || resource.startsWith("file:")) {
            return URI.create(resource);
        }
        return new File(resource).getAbsoluteFile().toURI();
    }

    public URI normalizeBaseUri(URI resource) {
        if (resource == null) {
            throw new IllegalArgumentException("Resource must not be null");
        }
        if ("classpath".equalsIgnoreCase(resource.getScheme()) && !resource.toString().startsWith("classpath:/")) {
            return URI.create(resource.toString().replace("classpath:", "classpath:/"));
        }
        if (resource.getScheme() == null || resource.getScheme().length() == 1) {
            return new File(resource.toString()).getAbsoluteFile().toURI();
        }
        return resource;
    }

    private URI rawUri(String resource) {
        try {
            return URI.create(resource.replace('\\', '/').replace(" ", "%20"));
        } catch (IllegalArgumentException e) {
            return new File(resource).toURI();
        }
    }

    private boolean isWindowsAbsolutePath(String resource) {
        return resource.length() > 2
                && Character.isLetter(resource.charAt(0))
                && resource.charAt(1) == ':'
                && (resource.charAt(2) == '/' || resource.charAt(2) == '\\');
    }

    private String loadRemote(URI resource) throws IOException {
        URLConnection connection = resource.toURL().openConnection();
        for (AuthenticationValue authValue : authentication) {
            if (authValue.getType() == AuthenticationValue.AuthenticationType.HEADER
                    && authValue.matches(resource.toURL())) {
                connection.setRequestProperty(authValue.getKey(), authValue.getValue());
            }
        }
        connection.setRequestProperty("Accept", "application/json, application/yaml, */*");
        connection.setRequestProperty("User-Agent", "zenwave-sdk");
        try (InputStream inputStream = connection.getInputStream()) {
            return readString(inputStream);
        } catch (IOException e) {
            throw sanitize(e);
        }
    }

    /**
     * Result of {@link #loadRemote(URI, String, String)}: {@code status} 200 (with {@code body}), 304 (not modified) or 404 (absent).
     * {@code etag}/{@code lastModified} are the validators sent by the server (may be null).
     */
    public record RemoteResource(int status, byte[] body, String etag, String lastModified) {}

    /**
     * Conditional GET of an http(s) resource with the configured authentication (HEADER and QUERY values whose url patterns
     * match). 404/410 are returned as status 404; other non 2xx/304 statuses throw. Error messages never include auth values.
     *
     * @param ifNoneMatch     ETag of a cached copy, or null
     * @param ifModifiedSince Last-Modified of a cached copy, or null
     */
    public RemoteResource loadRemote(URI resource, String ifNoneMatch, String ifModifiedSince) throws IOException {
        if (!isHttp(resource)) {
            throw new IOException("Not an http(s) resource: " + resource);
        }
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) withQueryAuthentication(resource).toURL().openConnection();
            for (AuthenticationValue authValue : authentication) {
                if (authValue.getType() == AuthenticationValue.AuthenticationType.HEADER && authValue.matches(resource.toURL())) {
                    connection.setRequestProperty(authValue.getKey(), authValue.getValue());
                }
            }
            connection.setRequestProperty("Accept", "*/*");
            connection.setRequestProperty("User-Agent", "zenwave-sdk");
            if (ifNoneMatch != null) {
                connection.setRequestProperty("If-None-Match", ifNoneMatch);
            }
            if (ifModifiedSince != null) {
                connection.setRequestProperty("If-Modified-Since", ifModifiedSince);
            }
            connection.setConnectTimeout(REMOTE_TIMEOUT_MILLIS);
            connection.setReadTimeout(REMOTE_TIMEOUT_MILLIS);
            int status = connection.getResponseCode();
            String etag = connection.getHeaderField("ETag");
            String lastModified = connection.getHeaderField("Last-Modified");
            if (status == HttpURLConnection.HTTP_NOT_MODIFIED) {
                return new RemoteResource(status, null, etag, lastModified);
            }
            if (status == HttpURLConnection.HTTP_NOT_FOUND || status == HttpURLConnection.HTTP_GONE) {
                return new RemoteResource(HttpURLConnection.HTTP_NOT_FOUND, null, etag, lastModified);
            }
            if (status < 200 || status >= 300) {
                throw new IOException("HTTP " + status + " loading " + resource);
            }
            try (InputStream inputStream = connection.getInputStream()) {
                return new RemoteResource(status, inputStream.readAllBytes(), etag, lastModified);
            }
        } catch (IOException e) {
            throw sanitize(e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static final Pattern USER_INFO = Pattern.compile("(?i)\\b([a-z][a-z0-9+.-]*://)[^/@\\s?#]+@");

    /** Text with URL user-info ({@code https://user:pass@host}) replaced by {@code ***}. */
    public static String redactUserInfo(String text) {
        return text == null ? null : USER_INFO.matcher(text).replaceAll("$1***@");
    }

    /** Text with URL user-info and the configured authentication values (raw and URL-encoded) replaced by {@code ***}. */
    public String redact(String text) {
        String result = redactUserInfo(text);
        if (result == null) {
            return null;
        }
        for (AuthenticationValue authValue : authentication) {
            String value = authValue.getValue();
            if (value != null && !value.isEmpty()) {
                result = result.replace(value, "***").replace(URLEncoder.encode(value, StandardCharsets.UTF_8), "***");
            }
        }
        return result;
    }

    /**
     * The exception as is if no message in its cause chain contains credentials, else an equivalent chain of
     * {@link IOException}s with redacted messages (raw causes are not chained).
     */
    IOException sanitize(IOException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String text = t.toString();
            if (!text.equals(redact(text))) {
                return (IOException) redacted(e);
            }
        }
        return e;
    }

    private Throwable redacted(Throwable t) {
        IOException copy = new IOException(redact(t instanceof IOException && t.getClass() == IOException.class ? t.getMessage() : t.toString()),
                t.getCause() != null && t.getCause() != t ? redacted(t.getCause()) : null);
        copy.setStackTrace(t.getStackTrace());
        return copy;
    }

    private static final int REMOTE_TIMEOUT_MILLIS = 30_000;

    private URI withQueryAuthentication(URI resource) throws IOException {
        StringBuilder params = new StringBuilder();
        for (AuthenticationValue authValue : authentication) {
            if (authValue.getType() == AuthenticationValue.AuthenticationType.QUERY && authValue.matches(resource.toURL())) {
                params.append(params.length() == 0 ? "" : "&")
                        .append(URLEncoder.encode(authValue.getKey(), StandardCharsets.UTF_8)).append('=')
                        .append(URLEncoder.encode(authValue.getValue(), StandardCharsets.UTF_8));
            }
        }
        if (params.length() == 0) {
            return resource;
        }
        String url = resource.toString();
        int hash = url.indexOf('#');
        String fragment = hash >= 0 ? url.substring(hash) : "";
        url = hash >= 0 ? url.substring(0, hash) : url;
        return URI.create(url + (url.contains("?") ? "&" : "?") + params + fragment);
    }

    private boolean isHttp(URI resource) {
        return "http".equalsIgnoreCase(resource.getScheme()) || "https".equalsIgnoreCase(resource.getScheme());
    }

    private String readString(InputStream inputStream) {
        return new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))
                .lines()
                .collect(Collectors.joining("\n"));
    }

    private String getClasspathResourcePath(URI resource) {
        String resourcePath = resource.getPath();
        if (resourcePath == null) {
            resourcePath = resource.getSchemeSpecificPart();
        }
        return Strings.CS.removeStart(resourcePath, "/");
    }
}
