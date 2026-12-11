package io.zenwave360.sdk.templating.sets;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import io.zenwave360.jsonrefparser.AuthenticationValue;

/**
 * Resolves the manifest top-level {@code include} list: references to other template sets (same syntax as {@code templates}:
 * relative folder resolved against the including set, {@code classpath:}, {@code .zip}, {@code https://}) used as extra lookup
 * roots for entry templates and partials. Included sets may be plain folders (manifest optional; its {@code requires} and
 * everything but its own {@code include} are ignored); includes are transitive, cycles are errors, and a remote set may only
 * include {@code https://} or {@code classpath:} sets.
 */
final class TemplateSetIncludes {

    /** Where the including set lives, which decides how relative references resolve. */
    enum From { LOCAL, CLASSPATH, REMOTE }

    private TemplateSetIncludes() {
    }

    /**
     * Opens the included sets in lookup order (depth first, each set before its own includes). Problems are added to
     * {@code errors} (prefixed); sources opened before a problem stay in the result, the caller closes them.
     */
    static List<TemplateSetSource> resolve(TemplateSetSource root, List<String> refs, List<AuthenticationValue> authentication, Map<String, ?> options,
            String prefix, List<String> errors) {
        List<TemplateSetSource> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        List<String> stack = new ArrayList<>();
        stack.add(root.getDescription());
        visit(root, refs, "include", authentication, options, prefix, errors, result, seen, stack);
        return result;
    }

    private static void visit(TemplateSetSource from, List<String> refs, String field, List<AuthenticationValue> authentication, Map<String, ?> options,
            String prefix, List<String> errors, List<TemplateSetSource> result, Set<String> seen, List<String> stack) {
        for (int i = 0; i < refs.size(); i++) {
            String where = prefix + field + "[" + i + "]: ";
            String ref = refs.get(i);
            TemplateSetSource included;
            try {
                included = resolveReference(from, ref).openSource(authentication, options);
            } catch (TemplateSetException e) {
                errors.add(where + e.getMessage());
                continue;
            } catch (RuntimeException e) {
                errors.add(where + "cannot open included template set '" + ref + "': " + (e.getCause() != null ? e.getCause().getMessage() : e.getMessage()));
                continue;
            }
            String id = included.getDescription();
            if (stack.contains(id)) {
                List<String> cycle = new ArrayList<>(stack.subList(stack.indexOf(id), stack.size()));
                cycle.add(id);
                errors.add(where + "include cycle: " + String.join(" -> ", cycle));
                included.close();
                continue;
            }
            if (!seen.add(id)) {
                included.close(); // already included (diamond): keeps its first position
                continue;
            }
            if (!(included instanceof HttpTemplateSetSource || included instanceof ClasspathTemplateSetSource) && !hasFiles(included)) { // cannot list remote sets nor classpath sets without manifest
                errors.add(where + "included template set '" + ref + "' (" + id + ") not found or empty");
                included.close();
                continue;
            }
            result.add(included);
            List<String> nested;
            try {
                nested = included.exists(TemplateSetSource.MANIFEST_FILE) ? TemplateSetManifestParser.readIncludes(included.readManifest(), id) : List.of();
            } catch (TemplateSetException e) {
                errors.addAll(e.getErrors().stream().map(m -> where + m).toList());
                continue;
            } catch (IOException | RuntimeException e) {
                errors.add(where + "cannot read manifest of included template set (" + id + "): " + e.getMessage());
                continue;
            }
            stack.add(id);
            visit(included, nested, "include[" + i + "] (" + id + ").include", authentication, options, prefix, errors, result, seen, stack);
            stack.remove(stack.size() - 1);
        }
    }

    private static boolean hasFiles(TemplateSetSource source) {
        try {
            return !source.list("").isEmpty();
        } catch (IOException | UnsupportedOperationException e) {
            return true;
        }
    }

    /** Reference to an include of {@code from}: relative paths resolve against the including set. */
    static TemplateSetReference resolveReference(TemplateSetSource from, String ref) {
        if (from instanceof HttpTemplateSetSource) {
            return resolveReference(From.REMOTE, null, ref);
        }
        if (from instanceof ClasspathTemplateSetSource classpath) {
            return resolveReference(From.CLASSPATH, classpath.dir(), ref);
        }
        if (from instanceof FolderTemplateSetSource folder) {
            return resolveReference(From.LOCAL, folder.root().toString(), ref);
        }
        if (from instanceof ZipTemplateSetSource zip) {
            Path parent = zip.zipPath().toAbsolutePath().getParent();
            return resolveReference(From.LOCAL, parent == null ? null : parent.toString(), ref);
        }
        return resolveReference(From.LOCAL, null, ref);
    }

    /**
     * @param from where the including set lives
     * @param base folder (LOCAL) or classpath directory (CLASSPATH) relative references resolve against; null = working directory / classpath root
     * @throws TemplateSetException with a message naming the problem (no prefix)
     */
    static TemplateSetReference resolveReference(From from, String base, String ref) {
        String trimmed = ref == null ? "" : ref.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            throw new TemplateSetException("empty reference");
        }
        if (trimmed.contains("#")) {
            throw new TemplateSetException("'" + ref + "': an included set is used as a whole, '#section' is not supported");
        }
        if (lower.startsWith("https://") || lower.startsWith("http://")) {
            return new TemplateSetReference(TemplateSetReference.Kind.REMOTE, trimmed, null);
        }
        if (lower.startsWith("classpath:")) {
            return new TemplateSetReference(TemplateSetReference.Kind.CLASSPATH, trimmed, null);
        }
        if (from == From.REMOTE) {
            throw new TemplateSetException("'" + ref + "': a remote template set can only include https:// or classpath: sets, not local paths or zip files");
        }
        if (from == From.CLASSPATH) {
            if (lower.endsWith(".zip")) {
                throw new TemplateSetException("'" + ref + "': a classpath template set cannot include zip files");
            }
            String normalized = TemplateSetSource.normalize(base == null || base.isEmpty() ? trimmed : base + "/" + trimmed);
            if (normalized == null || normalized.isEmpty()) {
                throw new TemplateSetException("'" + ref + "': invalid path (must be relative and stay on the classpath)");
            }
            return new TemplateSetReference(TemplateSetReference.Kind.CLASSPATH, "classpath:" + normalized, null);
        }
        return TemplateSetReference.parse(trimmed, base == null ? null : Path.of(base))
                .orElseThrow(() -> new TemplateSetException("'" + ref + "': not a template set (expected a directory, a .zip file, classpath: or https:// location"
                        + (base != null ? ", relative to " + base : "") + ")"));
    }
}
