package io.zenwave360.sdk.lint;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import io.zenwave360.language.eventflow.view.ZflTraceToMermaidTransformer;
import io.zenwave360.language.zfl.explore.ZflExploration;
import io.zenwave360.language.zfl.explore.ZflExplorationFinding;
import io.zenwave360.language.zfl.explore.ZflExplorationResult;
import io.zenwave360.language.zfl.explore.ZflExploredStep;
import io.zenwave360.language.zfl.explore.ZflFlowExplorer;
import io.zenwave360.language.zfl.semantic.ZflFlow;
import io.zenwave360.sdk.lint.LintDiagnostic.Severity;

/**
 * Model checker: explores every order in which the events and timers of each flow can happen over the lifecycles of its
 * ZDLs, and warns about stuck flows, wrong end states, unhandled events and states never reached. Each finding carries
 * the steps that lead to it, and the same steps as a Mermaid sequence diagram.
 */
public class ZflModelCheckerLinter implements Linter {

    @Override
    public boolean supports(LintContext context) {
        return context.zfl() != null;
    }

    @Override
    public void lint(LintContext context) {
        ZflSource zfl = context.zfl();
        if (!zfl.zdlsComplete()) {
            return; // reported by ZflSystemsLinter
        }
        // what the walk already reports, by line and view member
        Set<List<Object>> walked = zfl.crossCheck().getWalks().stream().flatMap(walk -> walk.getFindings().stream())
                .filter(finding -> finding.getMember() != null && finding.getSourceRef() != null)
                .map(finding -> List.<Object>of(finding.getSourceRef().getLine(), finding.getMember()))
                .collect(Collectors.toSet());
        for (ZflFlow flow : zfl.lint().getModel().getFlows()) {
            report(context, flow, new ZflFlowExplorer().explore(flow, zfl.zdls()), walked);
        }
    }

    private void report(LintContext context, ZflFlow flow, ZflExploration exploration, Set<List<Object>> walked) {
        int flowLine = flow.getSourceRef() != null ? flow.getSourceRef().getLine() : 1;
        var transformer = new ZflTraceToMermaidTransformer(flow);
        var findings = new ArrayList<ZflExplorationFinding>();
        exploration.getStarts().forEach(start -> findings.addAll(start.getFindings()));
        findings.addAll(exploration.getFindings());
        var seen = new HashSet<List<Object>>();
        for (var finding : findings) {
            int line = finding.getLine() != null ? finding.getLine() : flowLine;
            boolean inZdl = finding.getSystem() != null;
            String subject = finding.getSubject();
            if (!inZdl && subject != null && walked.contains(List.<Object>of(line, subject))) {
                continue;
            }
            // two starts can lead to the same finding
            if (!seen.add(List.of(finding.getCheck(), line, finding.getMessage()))) {
                continue;
            }
            String file = inZdl ? context.zfl().zdlFiles().getOrDefault(finding.getSystem(), context.file()) : context.file();
            String modelPath = "flows." + flow.getName() + (subject != null ? "#" + subject : "");
            context.report(new LintDiagnostic(file, line, 1, line, 1, Severity.warning, "zfl.explore." + finding.getCheck(),
                    finding.getMessage(), modelPath, trace(finding), transformer.finding(finding)));
        }
        if (exploration.getResult() == ZflExplorationResult.INCOMPLETE) {
            var reasons = new LinkedHashSet<String>();
            exploration.getStarts().forEach(start -> start.getIncomplete().forEach(reason -> reasons.add(reason.getKind() + ": " + reason.getDetail()
                    + (reason.getLine() != null ? ", line " + reason.getLine() : ""))));
            context.report(Severity.note, "zfl.explore.incomplete", "Flow " + flow.getName() + " was not fully explored: " + String.join("; ", reasons),
                    "flows." + flow.getName(), new int[] {0, 0, flowLine, 0, flowLine, 0});
        }
    }

    private static List<String> trace(ZflExplorationFinding finding) {
        return finding.getTrace().stream().map(step -> describe(step.getStep())).toList();
    }

    private static String describe(ZflExploredStep step) {
        String what = step.getTimer() != null ? "timer " + step.getTimer()
                : step.getCommand() != null ? step.getCommand()
                : step.getTrigger() != null ? step.getTrigger() : step.getKind().getLabel();
        var text = new StringBuilder(what);
        if (step.getLine() != null) {
            text.append(" (line ").append(step.getLine()).append(")");
        }
        if (!step.getDiff().isEmpty()) {
            text.append(" -> ").append(step.getDiff().entrySet().stream().map(e -> e.getKey() + ": " + e.getValue()).collect(Collectors.joining(", ")));
        }
        if (!step.getEmits().isEmpty()) {
            text.append(" emits ").append(String.join(", ", step.getEmits()));
        }
        return text.toString();
    }
}
