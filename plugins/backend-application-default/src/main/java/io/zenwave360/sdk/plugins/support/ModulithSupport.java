package io.zenwave360.sdk.plugins.support;

import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.zdl.utils.ZDLFindUtils;
import io.zenwave360.sdk.zdl.utils.ZDLListenerUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Spring Modulith metadata of the generated module. */
public final class ModulithSupport {

    private ModulithSupport() {
    }

    /** Whether the project has a common module: a {@code commonPackage} that is neither this module nor the root package. */
    public static boolean hasCommonModule(Map<String, Object> layout) {
        var commonPackage = layout.get("commonPackage");
        return commonPackage != null
                && !commonPackage.equals(layout.get("moduleBasePackage"))
                && !commonPackage.equals(layout.get("basePackage"));
    }

    /**
     * The {@code allowedDependencies} of the module: the common module, if there is one, and the modules referenced by
     * {@code @calls} and {@code @listener}, with all their named interfaces ({@code "bookings :: *"}) because services
     * and events are exposed as named interfaces.
     */
    public static List<String> allowedDependencies(Map<String, Object> zdl, Map<String, Object> layout,
            Map<String, Object> referencedModuleOptions) {
        var basePackage = (String) layout.get("basePackage");
        var dependencies = new LinkedHashSet<String>();
        if (hasCommonModule(layout)) {
            dependencies.add(moduleName((String) layout.get("commonPackage"), basePackage));
        }
        List<Map<String, Object>> methods = JSONPath.get(zdl, "$.services[*].methods[*]", List.of());
        for (Map<String, Object> method : methods) {
            for (String apiName : referencedApis(method)) {
                Map<String, Object> api = JSONPath.get(zdl, "$.apis['" + apiName + "']");
                Map<String, Object> referencedModel = api != null ? ZDLParser.getReferencedZdlModel(api) : null;
                if (referencedModel == null) {
                    continue; // reported where the reference is used: @calls and the generated listeners
                }
                var methodLabel = method.get("serviceName") + "." + method.get("name");
                var modulePackage = ZDLListenerUtils
                        .referencedModuleLayout(api, referencedModel, methodLabel, referencedModuleOptions).moduleBasePackage;
                if (!modulePackage.equals(layout.get("moduleBasePackage"))) {
                    dependencies.add(moduleName(modulePackage, basePackage) + " :: *");
                }
            }
        }
        return new ArrayList<>(dependencies);
    }

    /** Names of the {@code zdl} apis in the {@code @calls} and {@code @listener} of a method. */
    private static List<String> referencedApis(Map<String, Object> method) {
        var occurrences = new ArrayList<Object>(ZDLFindUtils.methodOptionOccurrences(method, "calls"));
        occurrences.addAll(ZDLListenerUtils.rawListenerOccurrences(method));
        return occurrences.stream()
                .map(occurrence -> occurrence instanceof Map<?, ?> map ? (String) map.get("zdl") : null)
                .filter(Objects::nonNull)
                .toList();
    }

    /** Spring Modulith names a module by its package relative to the root package of the application. */
    private static String moduleName(String modulePackage, String basePackage) {
        if (basePackage != null && modulePackage.startsWith(basePackage + ".")) {
            return modulePackage.substring(basePackage.length() + 1);
        }
        return modulePackage.substring(modulePackage.lastIndexOf('.') + 1);
    }
}
