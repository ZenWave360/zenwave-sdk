package io.zenwave360.sdk.lint;

import java.util.HashSet;

import io.zenwave360.language.zfl.semantic.ZflSemanticDiagnostic;
import io.zenwave360.language.zfl.walk.ZflFlowWalkKt;
import io.zenwave360.sdk.lint.LintDiagnostic.Severity;

/**
 * Checks the flows against the ZDL of each system: views, timers, calls and expected end states, each variant walked
 * over the lifecycles, and the services, commands and events that the ZDL lacks. A declared ZDL that cannot be read is
 * an error, and the checks that need it do not run.
 */
public class ZflSystemsLinter implements Linter {

    @Override
    public boolean supports(LintContext context) {
        return context.zfl() != null;
    }

    @Override
    public void lint(LintContext context) {
        ZflSource zfl = context.zfl();
        for (var unusable : zfl.unusableZdls()) {
            String path = "systems." + unusable.system();
            context.report(Severity.error, unusable.found() ? "zfl.zdl-invalid" : "zfl.zdl-not-found", unusable.reason(), path,
                    zfl.systemLocation(unusable.system()));
        }
        if (!zfl.zdlsComplete()) {
            return;
        }
        var result = zfl.crossCheck();
        var fromWalk = new HashSet<>(ZflFlowWalkKt.zflWalkDiagnostics(result.getWalks()));
        for (var finding : result.getDiagnostics()) {
            context.report(fromWalk.contains(finding) ? "zfl.walk" : "zfl.lint", finding);
        }
        for (var finding : result.getUsage()) {
            context.report(finding.getRuleId(), new ZflSemanticDiagnostic(finding.getMessage(), finding.getSeverity(), finding.getSourceRef()));
        }
    }
}
