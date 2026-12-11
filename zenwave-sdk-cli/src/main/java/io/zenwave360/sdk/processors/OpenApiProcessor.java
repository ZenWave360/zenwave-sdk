package io.zenwave360.sdk.processors;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.zenwave360.sdk.parsers.Model;
import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.jsonrefparser.$Ref;

public class OpenApiProcessor extends AbstractBaseProcessor implements Processor {

    /** Path item keys that are operations; any other key (summary, description, parameters, servers...) is not. */
    public static final Set<String> HTTP_METHODS = Set.of("get", "put", "post", "delete", "options", "head", "patch", "trace");

    @Override
    public Map<String, Object> process(Map<String, Object> contextModel) {
        Model apiModel = targetProperty != null ? (Model) contextModel.get(targetProperty) : (Model) contextModel;

        apiModel.getRefs().getOriginalRefsList().forEach(pair -> {
            if (pair.getValue() instanceof Map) {
                ((Map) pair.getValue()).put("x--original-$ref", pair.getKey().getRef());
            }
        });

        // Only HTTP-method keys of a path item are operations: `summary`/`description` (strings), shared `parameters`
        // (list), `servers` and `$ref` are not. Shared parameters are appended to each operation of the path item.
        List<Map<String, Object>> operations = new ArrayList<>();
        Map<String, Object> paths = JSONPath.get(apiModel, "$.paths", Collections.emptyMap());
        for (Map.Entry<String, Object> path : paths.entrySet()) {
            if (!(path.getValue() instanceof Map<?, ?> pathItemMap)) {
                continue;
            }
            Map<String, Object> pathItem = (Map<String, Object>) pathItemMap;
            List<Map<String, Object>> parentParameters = pathItem.get("parameters") instanceof List<?> list
                    ? (List<Map<String, Object>>) pathItem.remove("parameters")
                    : null;
            for (Map.Entry<String, Object> entry : pathItem.entrySet()) {
                if (!HTTP_METHODS.contains(entry.getKey()) || !(entry.getValue() instanceof Map<?, ?> operationMap)) {
                    continue;
                }
                Map<String, Object> operation = (Map<String, Object>) operationMap;
                addParentParametersToOperation(operation, parentParameters);
                addPathNameToOperation(operation, path.getKey());
                addHttpVerbToOperation(operation, entry.getKey());
                addNormalizedTagName(operation);
                addOperationIdVariants(operation);
                if (operation.get("operationId") != null) {
                    operations.add(operation);
                }
            }
        }

        for (Map<String, Object> operation : operations) {
            prepareOperationRequestInfo(apiModel, operation);
            simplifyOperationResponseInfo(apiModel, operation);
        }

        Map<String, Map> schemas = JSONPath.get(apiModel, "$.components.schemas", Collections.emptyMap());
        for (Map.Entry<String, Map> entry : schemas.entrySet()) {
            entry.getValue().put("x--schema-name", entry.getKey());
        }

        List<Map<String, Map>> properties = JSONPath.get(apiModel, "$.components.schemas..[?(@.properties)].properties", Collections.emptyList());
        for (Map<String, Map> property : properties) {
            for (Map.Entry<String, Map> entry : property.entrySet()) {
                if(entry.getValue() instanceof Map) {
                    entry.getValue().put("x--property-name", entry.getKey());
                }
            }
        }

        return contextModel;
    }

    private void addPathNameToOperation(Map<String, Object> operation, String path) {
        if (operation != null) {
            operation.put("x--path", path);
        }
    }

    private void addHttpVerbToOperation(Map<String, Object> operation, String operationType) {
        if (operation != null) {
            operation.put("x--httpVerb", operationType);
        }
    }

    private void addParentParametersToOperation(Map<String, Object> operation, List<Map<String, Object>> parentParameters) {
        if (operation != null && parentParameters != null && !parentParameters.isEmpty()) {
            if (!operation.containsKey("parameters")) {
                operation.put("parameters", new ArrayList<>());
            }
            List<Map<String, Object>> parameters = (List<Map<String, Object>>) operation.get("parameters");
            parameters.addAll(parentParameters);
        }
    }

    private void prepareOperationRequestInfo(Model apiModel, Map<String, Object> operation) {
        Map<String, Object> requestBodySchema = JSONPath.get(operation, "$.requestBody.content['application/json'].schema");
        if (requestBodySchema != null) {
            $Ref ref = apiModel.getRefs().getOriginalRef(requestBodySchema);
            operation.put("x--content-type", "application/json");
            operation.put("x--request-dto", getDtoName(ref));
            operation.put("x--request-schema", requestBodySchema);
        }
    }

    private void simplifyOperationResponseInfo(Model apiModel, Map<String, Object> operation) {
        Map<String, Map<String, Object>> responses = JSONPath.get(operation, "$.responses");
        if (responses != null) {
            operation.put("x--response", getSimplifiedResponseInfo(apiModel, responses.entrySet().stream().findFirst().get()));
            for (Map.Entry<String, Map<String, Object>> responseEntry : responses.entrySet()) {
                Map<String, Object> simplified = getSimplifiedResponseInfo(apiModel, responseEntry);
                responseEntry.getValue().putAll(simplified);
            }
        }
    }

    private Map<String, Object> getSimplifiedResponseInfo(Model apiModel, Map.Entry<String, Map<String, Object>> response) {
        Map<String, Object> simplified = new HashMap<>();
        simplified.put("x--statusCode", response.getKey());
        Map<String, Object> responseBodySchema = JSONPath.get(response.getValue(), "$.content['application/json'].schema");
        if (responseBodySchema != null) {
            $Ref ref = apiModel.getRefs().getOriginalRef(responseBodySchema);
            simplified.put("x--content-type", "application/json");
            simplified.put("x--response-schema", responseBodySchema);
            simplified.put("x--response-dto", getDtoName(ref));
        }
        return simplified;
    }

    private String getDtoName($Ref ref) {
        if (ref != null) {
            return ref.getRef().replace("#/components/schemas/", "");
        }
        return null;
    }

}
