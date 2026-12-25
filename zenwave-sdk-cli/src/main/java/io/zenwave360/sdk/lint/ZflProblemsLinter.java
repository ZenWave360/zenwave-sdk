package io.zenwave360.sdk.lint;

import java.util.List;
import java.util.Map;

import io.zenwave360.sdk.utils.JSONPath;

/** Reports what is wrong in the ZFL file alone: syntax errors and unresolved events, commands and outcomes. */
public class ZflProblemsLinter implements Linter {

    @Override
    public boolean supports(LintContext context) {
        return context.zfl() != null;
    }

    @Override
    public boolean requiresValidSyntax() {
        return false;
    }

    @Override
    public void lint(LintContext context) {
        // the parser problems come first, in the same order, then those of the semantic model
        var diagnostics = context.zfl().lint().getDiagnostics();
        if (!context.hasSyntaxErrors()) {
            diagnostics.forEach(diagnostic -> context.report("zfl.semantic", diagnostic));
            return;
        }
        // only the first syntax error: the parser loses its place after it, and what follows is noise
        List<Map<String, Object>> problems = JSONPath.get(context.zfl().model(), "$.problems[*]", List.of());
        List<Object> paths = problems.stream().map(problem -> problem.get("path")).toList();
        String kind = paths.contains("syntax") ? "syntax" : "parser";
        context.report("zfl." + kind, diagnostics.get(paths.indexOf(kind)));
    }
}
