package io.zenwave360.sdk.lint;

import java.nio.file.Path;
import java.util.List;

/**
 * Result of running the configured linters, passed from {@link LintProcessor} to {@link LintReportWriter}.
 *
 * @param notes lines that only the text report has
 * @param project the files of the linted project, or null
 */
record LintRun(Path root, int files, List<LintDiagnostic> diagnostics, List<String> toolFailures, List<String> notes, Project project) {

    /** A linted {@code project.md} and the files that its block names, with their paths as the report writes them. */
    record Project(String file, List<UsedFile> files) {}

    /**
     * @param kind the key of the block
     * @param from the place that has it, as it is written, or null for the repository itself
     */
    record UsedFile(String kind, String file, String from) {}

    static final String MODEL_PROPERTY = "lint";

    long errors() {
        return diagnostics.stream().filter(d -> d.severity() == LintDiagnostic.Severity.error).count();
    }

    long warnings() {
        return diagnostics.stream().filter(d -> d.severity() == LintDiagnostic.Severity.warning).count();
    }
}
