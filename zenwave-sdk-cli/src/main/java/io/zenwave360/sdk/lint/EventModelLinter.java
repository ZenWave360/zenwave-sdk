package io.zenwave360.sdk.lint;

import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * Reports the findings of the event model checks of dsl-kotlin, as they come: rule, severity, message, format and place.
 * The commands that go to another screen in their ZDL are reported there, with the edits that correct it.
 */
public class EventModelLinter implements Linter {

    @Override
    public boolean supports(LintContext context) {
        return context.eventModel() != null;
    }

    @Override
    public void lint(LintContext context) {
        var reading = context.eventModel().check();
        for (var finding : reading.getFindings()) {
            var place = finding.getSourceRef();
            context.report(LintDiagnostic.ofFormat(finding.getFormat(), context.file(), place.getLine(), place.getColumn(), finding.getEndColumn(),
                    LintContext.severity(finding.getSeverity()), finding.getRuleId(), finding.getMessage()));
        }
        if (reading.getModel() == null && reading.getFindings().isEmpty()) {
            context.note("no event model in this file");
        }
        if (reading.getModel() != null) {
            reportDestinationConflicts(context);
        }
    }

    private void reportDestinationConflicts(LintContext context) {
        try {
            for (var conflict : context.eventModel().destinationConflicts()) {
                context.report(LintDiagnostic.ofConflict(conflict, context.eventModel()::displayPath));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to read the event models of the folder", e);
        }
    }
}
