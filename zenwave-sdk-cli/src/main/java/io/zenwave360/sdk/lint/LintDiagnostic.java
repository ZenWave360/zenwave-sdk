package io.zenwave360.sdk.lint;

import java.util.List;

/**
 * A source-normalized lint finding. Lines and columns are one-based.
 *
 * @param trace the steps that lead to the finding, empty when it has none
 * @param mermaid the same steps as a Mermaid sequence diagram, or null
 */
public record LintDiagnostic(
        String file,
        int line,
        int column,
        int endLine,
        int endColumn,
        Severity severity,
        String ruleId,
        String message,
        String modelPath,
        List<String> trace,
        String mermaid) {

    public LintDiagnostic(String file, int line, int column, int endLine, int endColumn, Severity severity, String ruleId,
            String message, String modelPath) {
        this(file, line, column, endLine, endColumn, severity, ruleId, message, modelPath, List.of(), null);
    }

    public enum Severity {
        error, warning, note
    }
}
