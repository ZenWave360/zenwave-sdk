package io.zenwave360.sdk.generators;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;

import io.zenwave360.sdk.parsers.Model;
import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.processors.OpenApiProcessor;
import io.zenwave360.sdk.templating.TemplateInput;
import io.zenwave360.sdk.templating.TemplateOutput;
import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.zdl.GeneratedProjectFiles;
import io.zenwave360.sdk.zdl.ProjectTemplates;
import io.zenwave360.sdk.zdl.ZdlProjectTemplates;
import io.zenwave360.sdk.zdl.utils.ZDLFindUtils;

/**
 * Renders the OpenAPI slots of {@link ZdlProjectTemplates} for each OpenAPI document referenced from ZDL
 * {@code apis { openapi ... }}: OpenAPI is primary, ZDL is secondary (operations matched to service methods by
 * {@code operationId}, schemas to entities/inputs/outputs/enums by name).
 *
 * <p>Slots read only when {@link #templates} is a {@link ZdlProjectTemplates}; nothing is generated when no OpenAPI is referenced.
 * Two renders writing the same target file fail generation (instead of one silently overwriting the other).
 */
public class OpenApiAdaptersGenerator extends AbstractOpenAPIGenerator {

    private static final Set<String> HTTP_METHODS = OpenApiProcessor.HTTP_METHODS;

    public String zdlProperty = "zdl";

    public ProjectTemplates templates = new ZdlProjectTemplates();

    /** target file -> what rendered it, to fail on outputs that would overwrite each other. */
    private final Map<String, String> outputOrigins = new HashMap<>();

    protected Map<String, Object> getZDLModel(Map<String, Object> contextModel) {
        return (Map) contextModel.get(zdlProperty);
    }

    @Override
    public GeneratedProjectFiles generate(Map<String, Object> contextModel) {
        GeneratedProjectFiles files = new GeneratedProjectFiles();
        if (!(templates instanceof ZdlProjectTemplates slots) || !hasOpenApiTemplates(slots)) {
            return files;
        }
        outputOrigins.clear();
        Map<String, Object> zdl = getZDLModel(contextModel);
        Map<String, Map<String, Object>> apis = JSONPath.get(zdl, "$.apis", Map.of());
        for (Map<String, Object> api : apis.values()) {
            if ("openapi".equals(api.get("type")) && isProvider(api) && ZDLParser.getReferencedApiModel(api) != null) {
                generateApi(contextModel, zdl, api, slots, files);
            }
        }
        return files;
    }

    /** Only OpenAPI documents this service provides (role {@code provider}, the default); {@code client} apis are foreign contracts. */
    private static boolean isProvider(Map<String, Object> api) {
        return "provider".equals(java.util.Objects.toString(api.get("role"), "provider"));
    }

    private boolean hasOpenApiTemplates(ZdlProjectTemplates slots) {
        return !(slots.openApiByApiTemplates.isEmpty() && slots.openApiByServiceTemplates.isEmpty()
                && slots.openApiByOperationTemplates.isEmpty() && slots.openApiBySchemaTemplates.isEmpty());
    }

    private void generateApi(Map<String, Object> contextModel, Map<String, Object> zdl, Map<String, Object> api,
            ZdlProjectTemplates slots, GeneratedProjectFiles files) {
        Model openapi = ZDLParser.getReferencedApiModel(api);
        OpenApiProcessor processor = new OpenApiProcessor();
        processor.targetProperty = "api";
        processor.process(new HashMap<>(Map.of("api", openapi)));
        String apiName = (String) api.get("name");

        List<Map<String, Object>> operations = operations(openapi, zdl);
        Map<String, Object> apiModel = new LinkedHashMap<>();
        apiModel.put("api", api);
        apiModel.put("openapi", openapi);

        for (TemplateInput template : slots.openApiByApiTemplates) {
            files.singleFiles.addAll(render(contextModel, template, apiModel, Map.of("operations", operations),
                    "openApiByApi api '" + apiName + "'"));
        }

        for (Map<String, Object> group : operationsByService(operations, zdl)) {
            String origin = "openApiByService " + group.get("groupKind") + " group '" + group.get("groupName") + "' (api '" + apiName + "')";
            for (TemplateInput template : slots.openApiByServiceTemplates) {
                files.services.addAll(apiName + "/" + group.get("groupKind") + "/" + group.get("groupName"),
                        render(contextModel, template, apiModel, group, origin));
            }
        }

        for (Map<String, Object> operation : operations) {
            Map<String, Object> model = new HashMap<>();
            model.put("operation", operation);
            model.put("method", operation.get("zdlMethod"));
            model.put("service", operation.get("zdlService"));
            for (TemplateInput template : slots.openApiByOperationTemplates) {
                files.singleFiles.addAll(render(contextModel, template, apiModel, model,
                        "openApiByOperation " + operation.get("httpMethod") + " " + operation.get("path") + " (api '" + apiName + "')"));
            }
        }

        Map<String, Map<String, Object>> schemas = JSONPath.get(openapi, "$.components.schemas", Map.of());
        for (Map.Entry<String, Map<String, Object>> schema : schemas.entrySet()) {
            Map<String, Object> model = new HashMap<>();
            model.put("schemaName", schema.getKey());
            model.put("schema", schema.getValue());
            model.put("zdlType", findZdlType(schema.getKey(), zdl));
            for (TemplateInput template : slots.openApiBySchemaTemplates) {
                files.singleFiles.addAll(render(contextModel, template, apiModel, model,
                        "openApiBySchema schema '" + schema.getKey() + "' (api '" + apiName + "')"));
            }
        }
    }

    /** Operations in document order, as copies with {@code path}, {@code httpMethod} and match info ({@code zdlMethod}, {@code zdlService}, {@code matched}). */
    protected List<Map<String, Object>> operations(Model openapi, Map<String, Object> zdl) {
        List<Map<String, Object>> operations = new ArrayList<>();
        Map<String, Map<String, Object>> paths = JSONPath.get(openapi, "$.paths", Map.of());
        for (Map.Entry<String, Map<String, Object>> path : paths.entrySet()) {
            for (Map.Entry<String, Object> entry : path.getValue().entrySet()) {
                if (!HTTP_METHODS.contains(entry.getKey()) || !(entry.getValue() instanceof Map<?, ?> source)) {
                    continue;
                }
                Map<String, Object> operation = new LinkedHashMap<>((Map<String, Object>) source);
                if (!matchesOperationIds(operation, operationIds)) {
                    continue;
                }
                String operationId = (String) operation.get("operationId");
                Map<String, Object> method = operationId != null ? ZDLFindUtils.findServiceMethod(operationId, zdl) : null;
                Map<String, Object> service = method != null ? JSONPath.get(zdl, "$.services." + method.get("serviceName")) : null;
                operation.put("path", path.getKey());
                operation.put("httpMethod", entry.getKey());
                operation.put("zdlMethod", method);
                operation.put("zdlService", service);
                operation.put("matched", method != null);
                operations.add(operation);
            }
        }
        return operations;
    }

    /**
     * Groups by matched ZDL service ({@code groupKind} "service"), unmatched operations by first normalized tag, or
     * "Default" ({@code groupKind} "tag"). {@code groupName} (service or tag name) is the key for targets;
     * {@code service}/{@code serviceName} are the ZDL service and its name, null for tag groups. A service group and a
     * tag group may share a {@code groupName}: a target using only {@code groupName} then fails as a duplicate output.
     */
    protected List<Map<String, Object>> operationsByService(List<Map<String, Object>> operations, Map<String, Object> zdl) {
        Map<String, Map<String, Object>> groups = new LinkedHashMap<>();
        for (Map<String, Object> operation : operations) {
            Map<String, Object> service = (Map<String, Object>) operation.get("zdlService");
            String kind = service != null ? "service" : "tag";
            String name = service != null ? (String) service.get("name") : Objects.toString(operation.get("x--normalizedTagName"), "Default");
            Map<String, Object> group = groups.computeIfAbsent(kind + ":" + name, key -> {
                Map<String, Object> model = new HashMap<>();
                model.put("groupKind", kind);
                model.put("groupName", name);
                model.put("service", service);
                model.put("serviceName", service != null ? name : null);
                model.put("operations", new ArrayList<Map<String, Object>>());
                return model;
            });
            ((List<Map<String, Object>>) group.get("operations")).add(operation);
        }
        return new ArrayList<>(groups.values());
    }

    /** ZDL entity, input, output or enum named as the schema, after stripping {@code openApiModelNamePrefix}/{@code Suffix}; else null. */
    protected Map<String, Object> findZdlType(String schemaName, Map<String, Object> zdl) {
        String name = schemaName;
        if (StringUtils.isNotEmpty(openApiModelNamePrefix) && name.startsWith(openApiModelNamePrefix) && name.length() > openApiModelNamePrefix.length()) {
            name = name.substring(openApiModelNamePrefix.length());
        }
        if (StringUtils.isNotEmpty(openApiModelNameSuffix) && name.endsWith(openApiModelNameSuffix) && name.length() > openApiModelNameSuffix.length()) {
            name = name.substring(0, name.length() - openApiModelNameSuffix.length());
        }
        for (String collection : List.of("entities", "inputs", "outputs", "enums")) {
            Map<String, Object> types = (Map<String, Object>) zdl.get(collection);
            if (types != null && types.get(name) instanceof Map<?, ?> type) {
                return (Map<String, Object>) type;
            }
        }
        return null;
    }

    protected List<TemplateOutput> render(Map<String, Object> contextModel, TemplateInput template,
            Map<String, Object> apiModel, Map<String, Object> extModel, String origin) {
        Map<String, Object> model = new HashMap<>();
        // before the configuration map so an explicit option named "generator" keeps its existing meaning
        model.put("generator", new GeneratorMapView(this));
        model.putAll(asConfigurationMap());
        model.put("context", contextModel);
        model.put(zdlProperty, getZDLModel(contextModel));
        model.putAll(apiModel);
        model.putAll(extModel);
        model.putAll(templates.getDocumentedOptions());
        List<TemplateOutput> outputs = getTemplateEngine().processTemplates(model, List.of(template));
        for (TemplateOutput output : outputs) {
            String previous = outputOrigins.putIfAbsent(output.getTargetFile(), origin);
            if (previous != null) {
                throw new IllegalStateException("OpenAPI adapters: '" + output.getTargetFile() + "' would be written by both "
                        + previous + " and " + origin + " (template " + template.getTemplateLocation()
                        + "); make the target unique, e.g. with {{groupKind}}/{{groupName}}");
            }
        }
        return outputs;
    }
}
