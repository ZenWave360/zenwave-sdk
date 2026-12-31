package io.zenwave360.sdk.lint;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import io.zenwave360.language.zdl.ZdlModel;
import io.zenwave360.language.zdl.ZdlParser;
import io.zenwave360.language.zfl.ZflModel;
import io.zenwave360.language.zfl.ZflParser;
import io.zenwave360.language.zfl.lint.ZflLintResult;
import io.zenwave360.language.zfl.lint.ZflLinter;
import io.zenwave360.language.zfl.lint.ZflZdlLintResult;
import io.zenwave360.language.zfl.lint.ZflZdlLinter;
import io.zenwave360.sdk.parsers.SpecResourceLoader;
import io.zenwave360.sdk.utils.JSONPath;

/**
 * One parsed ZFL file with the ZDL model of each of its systems, read from the locations in their {@code @zdl}.
 * The checks themselves live in dsl-kotlin; the linters of this package only map their findings to the report.
 */
public final class ZflSource {

    /** A declared {@code @zdl} that cannot be used, and why. */
    record UnusableZdl(String system, boolean found, String reason) {}

    private final ZflModel model;
    private final ZflLintResult lint;
    private final Map<String, ZdlModel> zdls = new LinkedHashMap<>();
    private final Map<String, String> zdlFiles = new LinkedHashMap<>();
    private final List<String> zdlPaths = new ArrayList<>();
    private final List<UnusableZdl> unusableZdls = new ArrayList<>();
    private ZflZdlLintResult crossCheck;

    private ZflSource(ZflModel model, ZflLintResult lint) {
        this.model = model;
        this.lint = lint;
    }

    static ZflSource load(String zflFile, SpecResourceLoader loader, Function<String, String> displayPath) throws IOException {
        return load(zflFile, loader, displayPath, null);
    }

    /** With a {@code project}, its ZDLs go instead of other copies of the same module (spec:flows/project-spec#ps-r5). */
    static ZflSource load(String zflFile, SpecResourceLoader loader, Function<String, String> displayPath, ProjectSource project) throws IOException {
        URI uri = loader.toUri(zflFile);
        String text = loader.load(uri);
        var source = new ZflSource(new ZflParser().parseModel(text, zflFile), new ZflLinter().lint(text, zflFile));
        source.loadZdls(uri, loader, displayPath, project);
        return source;
    }

    /** Raw parser model of the ZFL file. */
    public Map<String, Object> model() {
        return model;
    }

    /** Semantic model of the ZFL file and the findings that need only that file. */
    public ZflLintResult lint() {
        return lint;
    }

    /** ZDL model of each system, by system name. */
    public Map<String, ZdlModel> zdls() {
        return zdls;
    }

    /** Reported path of the ZDL file of each system, by system name. */
    public Map<String, String> zdlFiles() {
        return zdlFiles;
    }

    /** The ZDLs that the {@code @zdl} of its systems lead to, as absolute paths or addresses. */
    List<String> zdlPaths() {
        return zdlPaths;
    }

    List<UnusableZdl> unusableZdls() {
        return unusableZdls;
    }

    /** Whether every declared ZDL was read: without one, checks against the ZDLs would report cascading false findings. */
    public boolean zdlsComplete() {
        return unusableZdls.isEmpty();
    }

    /** The findings of the flows against their ZDLs, computed once. */
    public ZflZdlLintResult crossCheck() {
        if (crossCheck == null) {
            crossCheck = new ZflZdlLinter().check(lint.getModel(), zdls);
        }
        return crossCheck;
    }

    int[] systemLocation(String system) {
        return JSONPath.get(model, "$.locations", Map.of()).get("systems." + system + ".name") instanceof int[] location ? location : null;
    }

    private void loadZdls(URI zfl, SpecResourceLoader loader, Function<String, String> displayPath, ProjectSource project) {
        var parsed = new LinkedHashMap<URI, ZdlModel>();
        for (var entry : model.getSystems().entrySet()) {
            Object declared = JSONPath.get(entry.getValue(), "$.options.zdl");
            List<?> locations = declared instanceof List<?> list ? list : declared != null ? List.of(declared) : List.of();
            if (locations.isEmpty()) {
                continue;
            }
            // the first location that can be read wins, as in the editor
            URI winner = null;
            for (Object location : locations) {
                URI uri = loader.resolve(location.toString(), zfl);
                try {
                    if (!parsed.containsKey(uri)) {
                        parsed.put(uri, new ZdlParser().parseModel(loader.load(uri)));
                    }
                    winner = uri;
                    zdlPaths.add(display(uri, Function.identity()));
                    if (project != null) {
                        var own = project.zdlInsteadOf(display(uri, Function.identity()), loader.load(uri));
                        if (own != null) {
                            winner = loader.toUri(own.path());
                            parsed.computeIfAbsent(winner, it -> new ZdlParser().parseModel(own.text()));
                        }
                    }
                    break;
                } catch (IOException | IllegalArgumentException e) {
                    // try the next location
                }
            }
            if (winner == null) {
                unusableZdls.add(new UnusableZdl(entry.getKey(), false, "ZDL of system " + entry.getKey() + " cannot be read: " + locations));
            } else if (LintContext.hasSyntaxErrors(parsed.get(winner))) {
                unusableZdls.add(new UnusableZdl(entry.getKey(), true, "ZDL of system " + entry.getKey() + " has syntax errors: " + display(winner, displayPath)));
            } else {
                zdls.put(entry.getKey(), parsed.get(winner));
                zdlFiles.put(entry.getKey(), display(winner, displayPath));
            }
        }
    }

    private static String display(URI uri, Function<String, String> displayPath) {
        return "file".equals(uri.getScheme()) ? displayPath.apply(Path.of(uri).toString()) : uri.toString();
    }
}
