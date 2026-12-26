package io.zenwave360.sdk.lint;

import java.util.Comparator;
import java.util.List;

import io.zenwave360.language.eventmodeling.navigation.DestinationConflict;
import io.zenwave360.language.eventmodeling.navigation.NavigationFix;
import io.zenwave360.language.eventmodeling.navigation.NavigationPlace;

/**
 * A source-normalized lint finding. Lines and columns are one-based.
 *
 * @param trace the steps that lead to the finding, empty when it has none
 * @param mermaid the same steps as a Mermaid sequence diagram, or null
 * @param format the id of the format of an event model, or null
 * @param eventModels where the event models say otherwise, for a finding in a ZDL, the one asked for first, or empty
 * @param fix the edits that correct it, which nothing applies, or null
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
        String mermaid,
        String format,
        List<NavigationPlace> eventModels,
        NavigationFix fix) {

    public LintDiagnostic(String file, int line, int column, int endLine, int endColumn, Severity severity, String ruleId,
            String message, String modelPath) {
        this(file, line, column, endLine, endColumn, severity, ruleId, message, modelPath, List.of(), null);
    }

    public LintDiagnostic(String file, int line, int column, int endLine, int endColumn, Severity severity, String ruleId,
            String message, String modelPath, List<String> trace, String mermaid) {
        this(file, line, column, endLine, endColumn, severity, ruleId, message, modelPath, trace, mermaid, null, List.of(), null);
    }

    /** A finding in an event model. */
    static LintDiagnostic ofFormat(String format, String file, int line, int column, int endColumn, Severity severity, String ruleId, String message) {
        return new LintDiagnostic(file, line, column, line, endColumn, severity, ruleId, message, null, List.of(), null, format, List.of(), null);
    }

    static LintDiagnostic ofConflict(DestinationConflict conflict, EventModelSource source) {
        NavigationPlace zdl = conflict.getPlace();
        NavigationFix fix = conflict.getFix();
        return new LintDiagnostic(source.displayPath(zdl.getFile()), zdl.getLine(), zdl.getColumn(), zdl.getLine(), zdl.getEndColumn(),
                LintContext.severity(conflict.getSeverity()), conflict.getRuleId(), conflict.getMessage(), null, List.of(), null, null,
                conflict.getEventModels().stream().sorted(Comparator.comparing(place -> !source.isHere(place)))
                        .map(place -> new NavigationPlace(source.displayPath(place.getFile()), place.getLine(), place.getColumn(), place.getEndColumn())).toList(),
                fix == null ? null : new NavigationFix(fix.getTitle(), source.displayPath(fix.getFile()), fix.getEdits()));
    }

    public enum Severity {
        error, warning, note
    }
}
