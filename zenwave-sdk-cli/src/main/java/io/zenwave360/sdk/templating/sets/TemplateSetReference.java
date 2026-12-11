package io.zenwave360.sdk.templating.sets;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import io.zenwave360.jsonrefparser.AuthenticationValue;

/**
 * A {@code templates} option value that denotes a template set: {@code <location>[#<section>]}.
 * The fragment (after the last {@code #}) selects the section by key or JSON pointer ({@code /generators/<key>}).
 * Detection order on the location: {@code new } (not a set), {@code https://}/{@code http://} (remote),
 * {@code classpath:}, {@code *.zip}, existing directory; anything else is not a set (class name / short name).
 */
public record TemplateSetReference(Kind kind, String location, String section) {

    public enum Kind { FOLDER, ZIP, CLASSPATH, REMOTE }

    /**
     * @param value   raw {@code templates} option value
     * @param baseDir directory relative zip/folder paths are resolved against; null = current working directory
     * @return the reference, or empty if the value is not a template set (existing behavior applies)
     * @throws TemplateSetException if the value has a {@code #section} fragment but the location is not a template set
     */
    public static Optional<TemplateSetReference> parse(String value, Path baseDir) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("new ")) {
            return Optional.empty();
        }
        int hash = trimmed.lastIndexOf('#');
        String location = hash >= 0 ? trimmed.substring(0, hash) : trimmed;
        String section = hash >= 0 ? trimmed.substring(hash + 1).trim() : null;
        if (section != null && section.isEmpty()) {
            section = null;
        }
        Optional<TemplateSetReference> reference = detect(location.trim(), section, baseDir);
        if (reference.isEmpty() && hash >= 0) {
            throw new TemplateSetException("templates '" + value + "': not a template set (expected a directory, a .zip file, classpath: or https:// location)");
        }
        return reference;
    }

    private static Optional<TemplateSetReference> detect(String location, String section, Path baseDir) {
        String lower = location.toLowerCase(Locale.ROOT);
        if (lower.startsWith("https://") || lower.startsWith("http://")) {
            return Optional.of(new TemplateSetReference(Kind.REMOTE, location, section));
        }
        if (lower.startsWith("classpath:")) {
            return Optional.of(new TemplateSetReference(Kind.CLASSPATH, location, section));
        }
        Path path;
        try {
            path = resolve(location, baseDir);
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
        if (lower.endsWith(".zip")) {
            return Optional.of(new TemplateSetReference(Kind.ZIP, path.toString(), section));
        }
        if (!location.isEmpty() && Files.isDirectory(path)) {
            return Optional.of(new TemplateSetReference(Kind.FOLDER, path.toString(), section));
        }
        return Optional.empty();
    }

    private static Path resolve(String location, Path baseDir) {
        Path path = Path.of(location);
        return baseDir != null && !path.isAbsolute() ? baseDir.resolve(path).normalize() : path;
    }

    /** Opens the set root; the caller closes it. */
    public TemplateSetSource openSource() {
        return openSource(List.of(), Map.of());
    }

    /**
     * Opens the set root; the caller closes it. Remote sets use {@code authentication} and the options
     * {@code templatesOffline}, {@code templatesRefresh}, {@code allowInsecureTemplates}.
     */
    public TemplateSetSource openSource(List<AuthenticationValue> authentication, Map<String, ?> options) {
        return switch (kind) {
            case FOLDER -> TemplateSetSource.folder(Path.of(location));
            case ZIP -> TemplateSetSource.zip(Path.of(location));
            case CLASSPATH -> TemplateSetSource.classpath(location);
            case REMOTE -> TemplateSetSource.http(location, authentication, options); // fragment already stripped: never sent
        };
    }

    /** Option value form: {@code location[#section]} (location resolved). */
    public String toOptionValue() {
        return section == null ? location : location + "#" + section;
    }
}
