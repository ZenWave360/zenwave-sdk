package io.zenwave360.sdk.plugins;

import java.util.*;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import com.github.jknack.handlebars.Handlebars;
import io.zenwave360.sdk.doc.DocumentedOption;
import io.zenwave360.sdk.generators.EntitiesToSchemasConverter;
import io.zenwave360.sdk.generators.Generator;
import io.zenwave360.sdk.utils.AntStyleMatcher;
import io.zenwave360.sdk.zdl.GeneratedProjectFiles;
import io.zenwave360.sdk.zdl.utils.ZDLCommandResultUtils;
import io.zenwave360.sdk.zdl.utils.ZDLFindUtils;
import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.templating.OutputFormatType;
import io.zenwave360.sdk.templating.TemplateInput;
import io.zenwave360.sdk.templating.TemplateOutput;
import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.utils.Maps;
import org.apache.commons.lang3.StringUtils;

public class ZDLToOpenAPIGenerator extends Generator {

    ObjectMapper mapper = new ObjectMapper(new YAMLFactory());

    public String sourceProperty = "zdl";

    @DocumentedOption(description = "API Title")
    public String title;

    @DocumentedOption(description = "OpenAPI document version (info.version). Defaults to the ZDL config version, or 0.0.1")
    public String version;

    @DocumentedOption(description = "DTO Suffix used for schemas in PATCH operations")
    public String dtoPatchSuffix = "Patch";

    @DocumentedOption(description = "Target file")
    public String targetFile = "openapi.yml";

    @DocumentedOption(description = "JsonSchema type for id fields and parameters.")
    public String idType = "string";

    @DocumentedOption(description = "JsonSchema type format for id fields and parameters.")
    public String idTypeFormat = null;


    @DocumentedOption(description = "Operation IDs to include. If empty, all operations will be included. (Supports Ant-style wildcards)")
    public List<String> operationIdsToInclude;

    @DocumentedOption(description = "Operation IDs to exclude. If not empty it will be applied to the processed operationIds to include. (Supports Ant-style wildcards)")
    public List<String> operationIdsToExclude;

    protected Map<String, Integer> httpStatusCodes = Map.of(
        "get", 200,
        "post", 201,
        "put", 200,
        "patch", 200,
        "delete", 204
    );

    public ZDLToOpenAPIGenerator withSourceProperty(String sourceProperty) {
        this.sourceProperty = sourceProperty;
        return this;
    }

    private Handlebars getHandlebars() {
        return ((HandlebarsEngine) super.getTemplateEngine()).getHandlebars();
    }

    private final TemplateInput zdlToOpenAPITemplate = new TemplateInput("io/zenwave360/sdk/plugins/ZDLToOpenAPIGenerator/ZDLToOpenAPI.yml", "{{targetFile}}").withMimeType(OutputFormatType.YAML);

    protected Map<String, Object> getZDLModel(Map<String, Object> contextModel) {
        return (Map) contextModel.get(sourceProperty);
    }

    {
        getHandlebars().registerHelper("serviceAggregates", (context, options) -> {
            Map service = options.hash("service", new HashMap<>());
            Map zdl = options.hash("zdl", new HashMap<>());
            List<String> aggregateNames = JSONPath.get(service, "$.aggregates", List.of());
            String aggregatesRegex = aggregateNames.isEmpty() ? "" : " =~ /(" + StringUtils.join(aggregateNames, "|") + ")/";
            return JSONPath.<List<Map<String, Object>>>get(zdl, "$.channels[*][*][?(@.operationId" + aggregatesRegex + ")]");
        });
        getHandlebars().registerHelper("httpResponseStatus", (context, options) -> {
            Map operation = (Map) context;
            var defaultStatus = httpStatusCodes.get(operation.get("httpMethod"));
            return JSONPath.get(operation, "$.httpOptions.status", defaultStatus);
        });
        getHandlebars().registerHelper("responseBodyCollectionSuffix", (context, options) -> {
            Map operation = (Map) context;
            var isArray = JSONPath.get(operation, "$.isResponseBodyArray", false);
            var paginated = JSONPath.get(operation, "$.paginated", false);
            if(isArray) {
                return paginated ? "Paginated" : "List";
            }
            return "";
        });
        getHandlebars().registerHelper("asTagName", (context, options) -> {
            if (context instanceof String) {
                return ((String) context).replaceAll("(Service|UseCases)", "");
            }
            return "Default";
        });
    }

    @Override
    public GeneratedProjectFiles generate(Map<String, Object> contextModel) {
        Map<String, Object> zdlModel = getZDLModel(contextModel);
        List<String> serviceNames = JSONPath.get(zdlModel, "$.options.options.service[*].value");
        ((Map) zdlModel).put("serviceNames", serviceNames);

        var paginatedEntities = ZDLFindUtils.findAllPaginatedEntities(zdlModel);
        var listedEntities = ZDLFindUtils.findAllEntitiesReturnedAsList(zdlModel);
        zdlModel.put("paginatedEntities", paginatedEntities);
        zdlModel.put("listedEntities", listedEntities);

        Map<String, Object> oasSchemas = new HashMap<>();
        Map<String, Object> schemas = new LinkedHashMap<>();
        JSONPath.set(oasSchemas, "components.schemas", schemas);

        var paths = JSONPath.get(zdlModel, "$.services[*].paths", List.<Map>of());

        EntitiesToSchemasConverter converter = new EntitiesToSchemasConverter().withIdType(idType, idTypeFormat);

        var methodsWithRest = JSONPath.get(zdlModel, "$.services[*].methods[*][?(@.options.get || @.options.post || @.options.put || @.options.delete || @.options.patch)]", Collections.<Map>emptyList());
        methodsWithRest = filterOperationsToInclude(methodsWithRest);
        List<Map<String, Object>> entities = filterSchemasToInclude(zdlModel, methodsWithRest);

        for (Map<String, Object> entity : entities) {
            String entityName = (String) entity.get("name");
            Map<String, Object> openAPISchema = converter.convertToSchema(entity, zdlModel);
            schemas.put(entityName, openAPISchema);

            if(listedEntities.contains(entityName)) {
                Map<String, Object> listSchema = Maps.of("type", "array", "items", Map.of("$ref", "#/components/schemas/" + entityName));
                schemas.put(entityName + "List", listSchema);
            }

            if(paginatedEntities.contains(entityName)) {
                Map<String, Object> paginatedSchema = new HashMap<>();
                paginatedSchema.put("allOf", List.of(
                        Map.of("$ref", "#/components/schemas/Page"),
                        Map.of("properties",
                                Map.of("content",
                                        Maps.of("type", "array", "items", Map.of("$ref", "#/components/schemas/" + entityName))))));
                schemas.put(entityName + "Paginated", paginatedSchema);
            }
        }

        // spec:dsl-kotlin/command-outcomes#co-r15: one Problem Details response per error status, the error output in `data`
        var problemOutputs = addErrorResponses(paths);
        if (problemOutputs != null) {
            schemas.put(PROBLEM_DETAILS_SCHEMA, problemDetailsSchema());
            for (String output : problemOutputs) {
                schemas.put(output + PROBLEM_SCHEMA_SUFFIX, Maps.of("allOf", List.of(
                        Map.of("$ref", "#/components/schemas/" + PROBLEM_DETAILS_SCHEMA),
                        Maps.of("type", "object", "required", List.of("data"),
                                "properties", Maps.of("data", Map.of("$ref", "#/components/schemas/" + output))))));
            }
        }
        // spec:dsl-kotlin/command-outcomes#co-r13: a standard field type return is an inline schema, not a $ref
        addPrimitiveResponseSchemas(paths, zdlModel);

        var methodsWithPatch = JSONPath.get(zdlModel, "$.services[*].methods[*][?(@.options.patch)]", Collections.<Map>emptyList());
        methodsWithPatch = filterOperationsToInclude(methodsWithPatch);
        List<String> entitiesForPatch = methodsWithPatch.stream().map(method -> (String) method.get("parameter")).collect(Collectors.toList());

        for (String entityName : entitiesForPatch) {
            if (entityName != null) {
                schemas.put(entityName + dtoPatchSuffix, Map.of("allOf", List.of(Map.of("$ref", "#/components/schemas/" + entityName))));
            }
        }

        String openAPISchemasString = null;
        try {
            openAPISchemasString = mapper.writeValueAsString(oasSchemas);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
        // remove first line
        openAPISchemasString = openAPISchemasString.substring(openAPISchemasString.indexOf("\n") + 1);

        // valid YAML when there are no operations or no schemas: `paths: {}`, and Page/parameters only when used
        boolean anyLegacy = JSONPath.get(zdlModel, "$.services[*].isLegacy", List.<Object>of()).contains(Boolean.TRUE);
        boolean anyPath = paths.stream().anyMatch(p -> p != null && !p.isEmpty());
        boolean includePagination = !paginatedEntities.isEmpty() || anyLegacy;
        zdlModel.put("hasPaths", anyPath || anyLegacy);
        zdlModel.put("includePagination", includePagination);
        if (schemas.isEmpty()) {
            openAPISchemasString = includePagination ? "components:\n  schemas:\n" : "components:\n  schemas: {}\n";
        }

        var template = generateTemplateOutput(contextModel, zdlToOpenAPITemplate, zdlModel, openAPISchemasString);

        var generatedProjectFiles = new GeneratedProjectFiles();
        generatedProjectFiles.singleFiles.add(template);
        return generatedProjectFiles;
    }

    public static final String PROBLEM_DETAILS_SCHEMA = "ProblemDetails";
    public static final String PROBLEM_SCHEMA_SUFFIX = "Problem";

    /**
     * Adds {@code errorResponses} to each operation with errors: {@code [{status, refs, description}]}, one per status in
     * status order, {@code refs} being the schema of each error with that status: {@code <Output>Problem} (Problem
     * Details with the output in {@code data}) or {@link #PROBLEM_DETAILS_SCHEMA}. Returns the outputs used as error
     * data (in order), or null when no operation has errors.
     */
    protected Set<String> addErrorResponses(List<Map> servicePaths) {
        Set<String> problemOutputs = null;
        for (Map<String, Object> operation : JSONPath.get(servicePaths, "$[*][*][*]", List.<Map<String, Object>>of())) {
            Map<String, Object> method = (Map<String, Object>) operation.get("serviceMethod");
            if (method == null || !ZDLCommandResultUtils.hasErrors(method)) {
                continue;
            }
            problemOutputs = problemOutputs != null ? problemOutputs : new LinkedHashSet<>();
            var byStatus = new TreeMap<Integer, List<String>>();
            var namesByStatus = new TreeMap<Integer, List<String>>();
            for (Map<String, Object> error : ZDLCommandResultUtils.methodErrors(method)) {
                var name = (String) error.get("name");
                boolean output = Boolean.TRUE.equals(error.get("output"));
                if (output) {
                    problemOutputs.add(name);
                }
                var ref = "#/components/schemas/" + (output ? name + PROBLEM_SCHEMA_SUFFIX : PROBLEM_DETAILS_SCHEMA);
                var status = ZDLCommandResultUtils.errorHttpStatus(method, name);
                namesByStatus.computeIfAbsent(status, s -> new ArrayList<>()).add(name);
                var refs = byStatus.computeIfAbsent(status, s -> new ArrayList<>());
                if (!refs.contains(ref)) {
                    refs.add(ref);
                }
            }
            var errorResponses = new ArrayList<Map<String, Object>>();
            byStatus.forEach((status, refs) -> errorResponses.add(Maps.of("status", String.valueOf(status), "refs", refs,
                    "description", String.join(" | ", namesByStatus.get(status)))));
            operation.put("errorResponses", errorResponses);
        }
        return problemOutputs;
    }

    /** RFC 9457 Problem Details, plus {@code error}: the error name, a stable code for clients. */
    protected Map<String, Object> problemDetailsSchema() {
        var properties = new LinkedHashMap<String, Object>();
        properties.put("type", Maps.of("type", "string", "format", "uri", "default", "about:blank"));
        properties.put("title", Maps.of("type", "string", "description", "Name of the error"));
        properties.put("status", Maps.of("type", "integer", "format", "int32"));
        properties.put("detail", Maps.of("type", "string"));
        properties.put("instance", Maps.of("type", "string", "format", "uri"));
        properties.put("error", Maps.of("type", "string", "description", "Name of the error"));
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("required", List.of("title", "status", "error"));
        schema.put("properties", properties);
        return schema;
    }

    /** {@code responseSchema}: the inline schema, as YAML lines, of operations returning a standard field type. */
    protected void addPrimitiveResponseSchemas(List<Map> servicePaths, Map<String, Object> zdlModel) {
        for (Map<String, Object> operation : JSONPath.get(servicePaths, "$[*][*][*]", List.<Map<String, Object>>of())) {
            Map<String, Object> method = (Map<String, Object>) operation.get("serviceMethod");
            if (ZDLCommandResultUtils.isBlobReturnType(method)) {
                operation.put("isBinaryResponse", true); // as @filedownload: binary body, Content-Disposition
            } else if (method != null && ZDLCommandResultUtils.isPrimitiveReturnType(method, zdlModel)) {
                Map<String, Object> schema = EntitiesToSchemasConverter.schemaTypeAndFormat((String) method.get("returnType"));
                if (Boolean.TRUE.equals(method.get("returnTypeIsArray"))) {
                    schema = Maps.of("type", "array", "items", schema);
                }
                try {
                    String yaml = mapper.writeValueAsString(schema).replaceFirst("^---\\s*\\n", "");
                    operation.put("responseSchema", yaml.stripTrailing().lines().map(line -> " ".repeat(16) + line).collect(Collectors.joining("\n")));
                } catch (JsonProcessingException e) {
                    throw new RuntimeException(e);
                }
            }
        }
    }

    protected List<Map> filterOperationsToInclude(List<Map> methods) {
        List<Map> includedMethods = methods;
        if (operationIdsToInclude != null && !operationIdsToInclude.isEmpty()) {
            includedMethods = methods.stream()
                    .filter(method -> operationIdsToInclude.stream()
                            .anyMatch(include -> AntStyleMatcher.match(include, (String) method.get("name"))))
                    .toList();
        }
        if (operationIdsToExclude != null && !operationIdsToExclude.isEmpty()) {
            includedMethods = includedMethods.stream()
                    .filter(method -> operationIdsToExclude.stream()
                            .noneMatch(exclude -> AntStyleMatcher.match(exclude, (String) method.get("name"))))
                    .toList();
        }
        return includedMethods;
    }

    protected List<Map<String, Object>> filterSchemasToInclude(Map<String, Object> model, List<Map> methodsWithCommands) {
        Map<String, Object> allEntitiesAndEnums = (Map) model.get("allEntitiesAndEnums");
        Map<String, Object> relationships = (Map) model.get("relationships");

        List<Map<String, Object>> schemasToInclude = new ArrayList<>();
        JSONPath.get(methodsWithCommands, "$.[*].parameter", List.of()).forEach(parameter -> {
            var entity = JSONPath.get(allEntitiesAndEnums, "$.['" + parameter + "']", null);
            if (entity != null) {
                if (JSONPath.get(entity, "$.options.inline", false)) {
                    var fields = JSONPath.get(entity, "$.fields[*].type", List.<String>of());
                    for (String type : fields) {
                        var inlineEntity = JSONPath.get(allEntitiesAndEnums, "$.['" + type + "']", null);
                        if(inlineEntity != null) {
                            schemasToInclude.add((Map) inlineEntity);
                        }
                    }
                } else {
                    schemasToInclude.add((Map) entity);
                }
            }
        });
        // error outputs are response bodies too (spec:dsl-kotlin/command-outcomes#co-r15)
        JSONPath.get(methodsWithCommands, "$.[*].errors[?(@.output == true)].name", List.of()).forEach(errorName -> {
            var output = JSONPath.get(allEntitiesAndEnums, "$.['" + errorName + "']", null);
            if (output != null && !schemasToInclude.contains(output)) {
                schemasToInclude.add((Map) output);
            }
        });
        JSONPath.get(methodsWithCommands, "$.[*].returnType", List.of()).forEach(parameter -> {
            var entity = JSONPath.get(allEntitiesAndEnums, "$.['" + parameter + "']", null);
            if(entity != null) {
                schemasToInclude.add((Map) entity);
            }
        });

        Set<String> includeNames = new HashSet<>();
        for (Map<String, Object> schema : schemasToInclude) {
            includeNames.add((String) schema.get("name"));
            addReferencedTypeToIncludeNames(schema, allEntitiesAndEnums, includeNames);
        }

        for (String includeName : new ArrayList<>(includeNames)) {
            Map<String, Object> entity = (Map) allEntitiesAndEnums.get(includeName);
            if (entity != null) {
                addRelationshipTypeToIncludeNames(entity, allEntitiesAndEnums, relationships, includeNames);
            }
        }

        List<Map<String, Object>> schemasToIncludeList = new ArrayList<>(schemasToInclude);
        for (String includeName : includeNames) {
            Map<String, Object> entity = (Map) allEntitiesAndEnums.get(includeName);
            if (entity != null) {
                schemasToIncludeList.add(entity);
            }
        }

        return schemasToIncludeList;
    }

    private void addRelationshipTypeToIncludeNames(Map<String, Object> entity, Map<String, Object> entitiesMap, Map<String, Object> relationships, Set<String> includeNames) {
        var entityName = entity.get("name");
        var relatedTypes = new HashSet<String>(JSONPath.get(relationships, "$..[?(@.from == '" + entityName + "')].to", List.of()));
        for (String fieldType : relatedTypes) {
            if (entitiesMap.containsKey(fieldType) && !includeNames.contains(fieldType)) {
                includeNames.add(fieldType);
                addReferencedTypeToIncludeNames((Map) entitiesMap.get(fieldType), entitiesMap, includeNames);
            }
        }
    }

    protected void addReferencedTypeToIncludeNames(Map<String, Object> entity, Map<String, Object> entitiesMap, Set<String> includeNames) {
        var fieldTypes = new HashSet<String>(JSONPath.get(entity, "$.fields[*].type", List.of()));
        for (String fieldType : fieldTypes) {
            if (entitiesMap.containsKey(fieldType) && !includeNames.contains(fieldType)) {
                includeNames.add(fieldType);
                addReferencedTypeToIncludeNames((Map) entitiesMap.get(fieldType), entitiesMap, includeNames);
            }
        }
    }


    public TemplateOutput generateTemplateOutput(Map<String, Object> contextModel, TemplateInput template, Map<String, Object> zdlModel, String schemasAsString) {
        Map<String, Object> model = new HashMap<>();
        model.putAll(this.asConfigurationMap());
        model.put("context", contextModel);
        model.put("zdlModel", zdlModel);
        model.put("schemasAsString", schemasAsString);
        String configVersion = JSONPath.get(zdlModel, "$.config.version", (String) null);
        model.put("apiVersion", StringUtils.firstNonBlank(version, configVersion, "0.0.1"));
        return getTemplateEngine().processTemplate(model, template);
    }
}
