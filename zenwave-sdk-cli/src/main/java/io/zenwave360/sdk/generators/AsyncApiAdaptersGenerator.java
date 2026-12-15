package io.zenwave360.sdk.generators;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.zenwave360.sdk.doc.DocumentedOption;
import io.zenwave360.sdk.options.asyncapi.AsyncapiOperationType;
import io.zenwave360.sdk.options.asyncapi.AsyncapiRoleType;
import io.zenwave360.sdk.parsers.Model;
import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.processors.AsyncApiProcessor;
import io.zenwave360.sdk.templating.TemplateInput;
import io.zenwave360.sdk.templating.TemplateOutput;
import io.zenwave360.sdk.utils.AsyncAPIUtils;
import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.utils.Maps;
import io.zenwave360.sdk.utils.NamingUtils;
import io.zenwave360.sdk.zdl.GeneratedProjectFiles;
import io.zenwave360.sdk.zdl.ProjectTemplates;
import io.zenwave360.sdk.zdl.layouts.ProjectLayout;
import io.zenwave360.sdk.zdl.utils.ZDLFindUtils;

/**
 * Generates adapters implementing the consumer side of the AsyncAPI documents referenced by the ZDL {@code apis}
 * (type {@code asyncapi}, with a resolvable {@code uri}). Consumer operations are matched to ZDL service methods
 * annotated with {@code @asyncapi} and each one gets an adapter plan ({@code adapterPlan}) classified by
 * {@link #classify(OperationMatch)} as {@code GENERATED} or {@code CUSTOM_REQUIRED} (with a {@code reason}). Renders
 * {@link ProjectTemplates#asyncApiAdapterByApiTemplates} (once per api with generated mappings) and
 * {@link ProjectTemplates#asyncApiAdapterByChannelTemplates} (once per channel).
 *
 * <p>Language neutral: runs whenever asyncapi apis are referenced and exposes neutral data only: schema names
 * ({@code x--adapterSchemaName}, {@code messageSchemaName}, {@code sourceType}), message payload schema
 * ({@code x--adapterPayloadSchema}, {@code payloadSchema}) and the matched ZDL method ({@code zdlMethod},
 * {@code inputName}, {@code input}, {@code outputName}). Default classification: {@code GENERATED} when exactly one
 * ZDL method matches the operation and the operation has exactly one message, {@code CUSTOM_REQUIRED} otherwise.
 * Language flavours (e.g. Java packages, {@code x--javaType} and MapStruct rules in the backend subclass) plug in
 * through the protected hooks. It never generates the AsyncAPI contract itself (configure {@code asyncapi-generator}
 * separately).
 */
public class AsyncApiAdaptersGenerator extends AbstractAsyncapiGenerator {

    public enum MappingClassification {
        GENERATED,
        CUSTOM_REQUIRED
    }

    private final Logger log = LoggerFactory.getLogger(getClass());

    public ProjectLayout layout;

    public ProjectTemplates templates;

    @DocumentedOption(description = "Consumer interface prefix; must match asyncapi-generator.")
    public String consumerServicePrefix = "I";

    @DocumentedOption(description = "Consumer interface suffix; must match asyncapi-generator.")
    public String consumerServiceSuffix = "ConsumerService";

    @DocumentedOption(description = "Model type prefix; must match the generated AsyncAPI models.")
    public String modelNamePrefix = "";

    @DocumentedOption(description = "Model type suffix; must match the generated AsyncAPI models.")
    public String modelNameSuffix = "";

    private Model adapterApiModel;
    private String currentApiName;
    private int asyncApiCount;

    /** An AsyncAPI consumer operation with its distinct messages and the ZDL service methods matching it (never empty). */
    protected record OperationMatch(Map<String, Object> operation, List<Map<String, Object>> messages,
            List<Map<String, Object>> serviceMethods, Map<String, Object> zdl) {}

    {
        templates = new ProjectTemplates();
    }

    /** Whether this generator runs at all: always for the generic generator. */
    protected boolean isEnabled() {
        return true;
    }

    /** Type name of the ZDL input a generated mapping targets. */
    protected String targetType(String inputName) {
        return inputName;
    }

    /** Type name of the ZDL service an adapter calls. */
    protected String serviceType(String serviceName) {
        return serviceName;
    }

    /** Type name of the generated consumer interface an adapter implements ({@code consumerServiceInterfaceType}). */
    protected String consumerServiceType(String consumerServiceInterfaceName) {
        return consumerServiceInterfaceName;
    }

    /** Type name of a message payload, the {@code sourceType} of a generated mapping: schema name with {@code modelNamePrefix}/{@code Suffix}. */
    protected String sourceType(Map<String, Object> message) {
        String schemaName = schemaName(message);
        return StringUtils.isBlank(schemaName) ? null : modelNamePrefix + schemaName + modelNameSuffix;
    }

    /** Key used to drop duplicated messages of an operation: the payload schema name. */
    protected String messageKey(Map<String, Object> message) {
        return Objects.toString(schemaName(message), "");
    }

    /** Adds language specific keys to a (copied) operation message; no-op by default. */
    protected void customizeMessage(Map<String, Object> operation, Map<String, Object> message) {}

    /** Adds language specific keys (e.g. packages) to the api template model; no-op by default. */
    protected void customizeApiModel(Map<String, Object> api, Map<String, Object> apiConfig, Map<String, Object> apiModel) {}

    /**
     * Mapping classification policy: returns null for {@code GENERATED} or the reason it is {@code CUSTOM_REQUIRED}.
     * Default: exactly one matching ZDL method and exactly one message.
     */
    protected String classify(OperationMatch match) {
        if (match.serviceMethods().size() != 1) {
            return "more than one ZDL service method matches the AsyncAPI operation";
        }
        if (match.messages().size() != 1) {
            return "the operation does not have exactly one consumable message";
        }
        return null;
    }

    @Override
    public GeneratedProjectFiles generate(Map<String, Object> contextModel) {
        GeneratedProjectFiles files = new GeneratedProjectFiles();
        if (!isEnabled()) {
            return files;
        }

        Map<String, Object> zdl = (Map<String, Object>) contextModel.get("zdl");
        Map<String, Map<String, Object>> apis = JSONPath.get(zdl, "$.apis", Map.of());
        List<Map<String, Object>> declaredAsyncApis = apis.values().stream()
                .filter(api -> Objects.equals("asyncapi", api.get("type")))
                .toList();
        asyncApiCount = declaredAsyncApis.size();
        List<Map<String, Object>> asyncApis = declaredAsyncApis.stream()
                .filter(api -> ZDLParser.getReferencedApiModel(api) != null)
                .toList();

        for (Map<String, Object> api : asyncApis) {
            files.addAll(generateApi(contextModel, api));
        }
        return files;
    }

    private GeneratedProjectFiles generateApi(Map<String, Object> contextModel, Map<String, Object> api) {
        currentApiName = (String) api.get("name");
        adapterApiModel = ZDLParser.getReferencedApiModel(api);
        configureReferencedApi(api);
        Map<String, Object> apiModel = apiTemplateModel(api);

        AsyncApiProcessor processor = new AsyncApiProcessor();
        processor.targetProperty = "api";
        processor.modelNamePrefix = modelNamePrefix;
        processor.modelNameSuffix = modelNameSuffix;
        processor.process(new HashMap<>(Map.of("api", adapterApiModel)));

        List<Map<String, Object>> consumerOperations = new ArrayList<>();
        consumerOperations.addAll(filterConsumerOperations(
                getSubscribeOperationsGroupedByTag(adapterApiModel), AsyncapiOperationType.subscribe));
        consumerOperations.addAll(filterConsumerOperations(
                getPublishOperationsGroupedByTag(adapterApiModel), AsyncapiOperationType.publish));

        List<Map<String, Object>> plannedOperations = consumerOperations.stream()
                .map(operation -> planOperation(contextModel, operation))
                .filter(Objects::nonNull)
                .toList();
        List<Map<String, Object>> generatedMappings = generatedMappings(plannedOperations);

        GeneratedProjectFiles files = new GeneratedProjectFiles();
        if (!generatedMappings.isEmpty()) {
            for (TemplateInput template : templates.asyncApiAdapterByApiTemplates) {
                files.singleFiles.addAll(generateTemplate(contextModel, template, apiModel,
                        Map.of("generatedMappings", generatedMappings)));
            }
        }
        for (Map<String, Object> channel : operationsByChannel(plannedOperations).values()) {
            for (TemplateInput template : templates.asyncApiAdapterByChannelTemplates) {
                files.singleFiles.addAll(generateTemplate(contextModel, template, apiModel, channel));
            }
        }
        return files;
    }

    private void configureReferencedApi(Map<String, Object> api) {
        role = AsyncapiRoleType.valueOf(Objects.toString(api.get("role"), AsyncapiRoleType.provider.name()));
    }

    private List<Map<String, Object>> filterConsumerOperations(
            Map<String, List<Map<String, Object>>> operationsByTags, AsyncapiOperationType operationType) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (operationsByTags == null) {
            return result;
        }
        OperationRoleType roleType = OperationRoleType.valueOf(role, operationType);
        if (roleType != null && !roleType.isProducer()) {
            operationsByTags.values().forEach(result::addAll);
        }
        return result;
    }

    /** Plans an operation matched to ZDL methods (null when none matches: not implemented by this module). */
    private Map<String, Object> planOperation(Map<String, Object> contextModel, Map<String, Object> operation) {
        Map<String, Object> zdl = (Map<String, Object>) contextModel.get("zdl");
        List<Map<String, Object>> matchingMethods = findServiceMethods(operation, zdl);
        if (matchingMethods.isEmpty()) {
            return null; // This referenced API operation is not implemented by this module.
        }
        Map<String, Object> plannedOperation = new LinkedHashMap<>(operation);
        List<Map<String, Object>> messages = distinctMessages(operation);
        plannedOperation.put("adapterMessages", messages);

        Map<String, Object> plan = new LinkedHashMap<>();
        Map<String, Object> serviceMethod = matchingMethods.size() == 1 ? matchingMethods.get(0) : null;
        String inputName = serviceMethod != null ? (String) serviceMethod.get("parameter") : null;
        if (serviceMethod != null) {
            addServiceDependency(plan, serviceMethod);
            plan.put("zdlMethod", serviceMethod);
            plan.put("inputName", inputName);
            plan.put("input", StringUtils.isBlank(inputName) ? null : JSONPath.get(zdl, "$.inputs['" + inputName + "']"));
            plan.put("outputName", serviceMethod.get("returnType"));
        }
        Map<String, Object> message = messages.size() == 1 ? messages.get(0) : null;
        if (message != null) {
            plan.put("messageSchemaName", schemaName(message));
            plan.put("payloadSchema", payloadSchema(message));
        }

        String reason = classify(new OperationMatch(operation, messages, matchingMethods, zdl));
        if (reason != null) {
            plan.put("classification", MappingClassification.CUSTOM_REQUIRED.name());
            plan.put("generated", false);
            plan.put("reason", reason);
        } else {
            plan.put("classification", MappingClassification.GENERATED.name());
            plan.put("generated", true);
            plan.put("targetType", StringUtils.isBlank(inputName) ? null : targetType(inputName));
            plan.put("sourceType", message != null ? sourceType(message) : null);
            plan.put("mapperMethodName", serviceMethod != null ? serviceMethod.get("name") + "Input" : null);
        }
        plannedOperation.put("adapterPlan", plan);
        addAdapterMethodNames(plannedOperation, messages);
        logPlan(plannedOperation);
        return plannedOperation;
    }

    private void addServiceDependency(Map<String, Object> plan, Map<String, Object> serviceMethod) {
        String serviceName = (String) serviceMethod.get("serviceName");
        plan.put("serviceName", serviceName);
        plan.put("serviceType", serviceType(serviceName));
        plan.put("serviceVariable", NamingUtils.asInstanceName(serviceName));
        plan.put("serviceMethodName", serviceMethod.get("name"));
    }

    private void logPlan(Map<String, Object> operation) {
        log.debug("AsyncAPI adapter plan for {} in {}: {} ({})", operation.get("operationId"), currentApiName,
                JSONPath.get(operation, "$.adapterPlan.classification"),
                JSONPath.get(operation, "$.adapterPlan.reason"));
    }

    private List<Map<String, Object>> distinctMessages(Map<String, Object> operation) {
        List<Map<String, Object>> messages = AsyncAPIUtils.operationMessages(
                adapterApiModel, (String) operation.get("operationId"));
        Set<String> signatures = new LinkedHashSet<>();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> original : messages) {
            Map<String, Object> message = new LinkedHashMap<>(original);
            if (signatures.add(messageKey(message))) {
                message.put("x--adapterSchemaName", schemaName(message));
                message.put("x--adapterPayloadSchema", payloadSchema(message));
                customizeMessage(operation, message);
                result.add(message);
            }
        }
        return result;
    }

    private void addAdapterMethodNames(Map<String, Object> operation, List<Map<String, Object>> messages) {
        for (Map<String, Object> message : messages) {
            String methodName = (String) operation.get("operationId");
            message.put("x--adapterMethodName", methodName);
        }
    }

    private List<Map<String, Object>> findServiceMethods(Map<String, Object> operation, Map<String, Object> zdl) {
        String operationId = (String) operation.get("operationId");
        String channel = (String) operation.get("x--channel");
        List<Map<String, Object>> methods = JSONPath.get(zdl, "$.services[*].methods[*]", List.of());
        List<Map<String, Object>> candidates = methods.stream()
                .filter(method -> !currentApiOccurrences(method).isEmpty())
                .toList();
        List<Map<String, Object>> byOperation = candidates.stream()
                .filter(method -> Objects.equals(operationId, method.get("name"))
                        || currentApiOccurrences(method).stream()
                                .anyMatch(occurrence -> Objects.equals(operationId, occurrence.get("operationId"))))
                .toList();
        if (!byOperation.isEmpty()) {
            return byOperation;
        }
        return candidates.stream()
                .filter(method -> currentApiOccurrences(method).stream()
                        .anyMatch(occurrence -> Objects.equals(channel, occurrence.get("channel"))))
                .toList();
    }

    /** {@code @asyncapi} occurrences of a method (one per annotation) that belong to the current API. */
    private List<Map<String, Object>> currentApiOccurrences(Map<String, Object> method) {
        return ZDLFindUtils.methodOptionOccurrences(method, "asyncapi").stream()
                .map(value -> value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.<String, Object>of())
                .filter(this::belongsToCurrentApi)
                .toList();
    }

    private boolean belongsToCurrentApi(Map<String, Object> asyncapiOccurrence) {
        Object apiName = asyncapiOccurrence.get("api");
        return Objects.equals(currentApiName, apiName) || (apiName == null && asyncApiCount == 1);
    }

    /** Payload schema of a message (the nested {@code payload.schema} when present). */
    protected Object payloadSchema(Map<String, Object> message) {
        Object payload = message.get("payload");
        Object nestedSchema = JSONPath.get(payload, "$.schema");
        return nestedSchema != null ? nestedSchema : payload;
    }

    /** Payload schema name ({@code components.schemas} key), else the message name or id. */
    protected String schemaName(Map<String, Object> message) {
        String schemaName = JSONPath.getFirst(message, "$.payload.schema.x--schema-name", "$.payload.x--schema-name");
        if (StringUtils.isNotBlank(schemaName)) {
            return schemaName;
        }
        return (String) ObjectUtils.firstNonNull(message.get("name"), message.get("messageId"));
    }

    /** Generated plans with both source and target types, distinct by mapper method and types. */
    private List<Map<String, Object>> generatedMappings(List<Map<String, Object>> operations) {
        Map<String, Map<String, Object>> mappings = new LinkedHashMap<>();
        for (Map<String, Object> operation : operations) {
            Map<String, Object> plan = (Map<String, Object>) operation.get("adapterPlan");
            if (Boolean.TRUE.equals(plan.get("generated")) && plan.get("sourceType") != null && plan.get("targetType") != null) {
                String key = plan.get("mapperMethodName") + ":" + plan.get("sourceType") + ":" + plan.get("targetType");
                mappings.putIfAbsent(key, plan);
            }
        }
        return new ArrayList<>(mappings.values());
    }

    private Map<String, Map<String, Object>> operationsByChannel(List<Map<String, Object>> operations) {
        Map<String, Map<String, Object>> channels = new LinkedHashMap<>();
        for (Map<String, Object> operation : operations) {
            String channelName = Objects.toString(operation.get("x--channel"), operation.get("operationId").toString());
            Map<String, Object> channel = channels.computeIfAbsent(channelName, this::channelModel);
            ((List<Map<String, Object>>) channel.get("operations")).add(operation);
            Map<String, Object> plan = (Map<String, Object>) operation.get("adapterPlan");
            if (StringUtils.isNotBlank((String) plan.get("serviceType"))) {
                Map<String, Map<String, Object>> dependencies =
                        (Map<String, Map<String, Object>>) channel.get("serviceDependenciesByType");
                dependencies.putIfAbsent((String) plan.get("serviceType"), Map.of(
                        "serviceType", plan.get("serviceType"),
                        "serviceVariable", plan.get("serviceVariable")));
            }
        }
        for (Map<String, Object> channel : channels.values()) {
            Map<String, Map<String, Object>> dependencies =
                    (Map<String, Map<String, Object>>) channel.remove("serviceDependenciesByType");
            channel.put("serviceDependencies", new ArrayList<>(dependencies.values()));
            channel.put("hasServiceDependencies", !dependencies.isEmpty());
            List<Map<String, Object>> channelOperations = (List<Map<String, Object>>) channel.get("operations");
            channel.put("hasGeneratedMappings", channelOperations.stream()
                    .anyMatch(operation -> Boolean.TRUE.equals(
                            JSONPath.get(operation, "$.adapterPlan.generated", false))));
            channel.put("hasConstructorDependencies", !dependencies.isEmpty());
        }
        return channels;
    }

    private Map<String, Object> channelModel(String channelName) {
        String channelClassName = NamingUtils.camelCase(channelName);
        Map<String, Object> channel = new LinkedHashMap<>();
        channel.put("channelName", channelName);
        channel.put("consumerServiceInterfaceName", consumerServicePrefix + channelClassName + consumerServiceSuffix);
        channel.put("consumerServiceInterfaceType", consumerServiceType(
                consumerServicePrefix + channelClassName + consumerServiceSuffix));
        channel.put("consumerServiceName", channelClassName + consumerServiceSuffix);
        channel.put("operations", new ArrayList<Map<String, Object>>());
        channel.put("serviceDependenciesByType", new LinkedHashMap<String, Map<String, Object>>());
        return channel;
    }

    /** Consumer interface name of the operation channel (prefix + channel + suffix). */
    protected String consumerServiceInterfaceName(Map<String, Object> operation) {
        return consumerServicePrefix + NamingUtils.camelCase((String) operation.get("x--channel"))
                + consumerServiceSuffix;
    }

    private Map<String, Object> apiTemplateModel(Map<String, Object> api) {
        Map<String, Object> model = new LinkedHashMap<>();
        String apiId = apiId(api);
        model.put("apiId", apiId);
        model.put("apiName", api.get("name"));
        model.put("asyncapiAdaptersModulePrefix", asyncapiAdaptersModulePrefix());
        Map<String, Object> apiConfig = JSONPath.get(api, "$.config", Map.of());

        Map<String, Object> layoutOptions = configuration != null
                ? Maps.copy(configuration.getOptions())
                : new LinkedHashMap<>();
        layoutOptions.put("apiId", apiId);
        ProjectLayout apiLayout = configuration != null && configuration.layout != null
                ? configuration.layout.processedLayout(layoutOptions)
                : layout;
        Map<String, Object> apiLayoutModel = apiLayout != null ? new LinkedHashMap<>(apiLayout.asMap()) : new LinkedHashMap<>();
        model.put("layout", apiLayoutModel);
        customizeApiModel(api, apiConfig, model);
        return model;
    }

    private String apiId(Map<String, Object> api) {
        Map<String, Object> apiConfig = JSONPath.get(api, "$.config", Map.of());
        String explicit = Objects.toString(apiConfig.get("apiId"), null);
        if (StringUtils.isNotBlank(explicit)) {
            return explicit;
        }
        String name = Objects.toString(api.get("name"), "asyncapi")
                .replaceFirst("(?i)(AsyncAPI|API)$", "");
        return NamingUtils.asInstanceName(name);
    }

    private String asyncapiAdaptersModulePrefix() {
        Object prefix = additionalProperties.get("mavenModulesPrefix");
        return prefix instanceof String value && StringUtils.isNotBlank(value) ? value + "-core-impl/" : "";
    }

    /** Renders an inline option template ({@code {{apiId}}}, configuration options...) against the api model. */
    protected String resolve(String template, Map<String, Object> apiModel) {
        Map<String, Object> model = new HashMap<>(asConfigurationMap());
        model.putAll(apiModel);
        try {
            return getTemplateEngine().processInline(template, model);
        } catch (IOException e) {
            throw new IllegalArgumentException("Unable to resolve AsyncAPI adapter option: " + template, e);
        }
    }

    private List<TemplateOutput> generateTemplate(Map<String, Object> contextModel, TemplateInput template,
            Map<String, Object> apiModel, Map<String, Object> extensionModel) {
        Map<String, Object> model = new HashMap<>();
        // before the configuration map so an explicit option named "generator" keeps its existing meaning
        model.put("generator", new GeneratorMapView(this));
        model.putAll(asConfigurationMap());
        model.putAll(templates.getDocumentedOptions());
        model.put("context", contextModel);
        model.put("zdl", contextModel.get("zdl"));
        model.put("asyncapi", adapterApiModel);
        model.putAll(apiModel);
        model.putAll(extensionModel);
        // processTemplates: a template skipped by its `when` renders nothing
        return getTemplateEngine().processTemplates(model, List.of(template));
    }

    @Override
    protected Templates configureTemplates() {
        return new Templates(templates.getTemplatesFolder());
    }
}
