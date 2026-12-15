package io.zenwave360.sdk.plugins;

import java.util.Map;
import java.util.Objects;

import org.apache.commons.lang3.StringUtils;

import io.zenwave360.sdk.doc.DocumentedOption;
import io.zenwave360.sdk.generators.AsyncApiAdaptersGenerator;
import io.zenwave360.sdk.options.ProgrammingStyle;
import io.zenwave360.sdk.utils.JSONPath;

/**
 * Generates backend-owned implementations of consumer interfaces generated separately by
 * {@code asyncapi-generator}. It reads each referenced AsyncAPI model, but deliberately never
 * invokes AsyncAPI code generation: Maven must configure that plugin as a separate execution.
 *
 * <p>Java flavour of {@link AsyncApiAdaptersGenerator}: opt-in ({@code implementEventListeners}, imperative style only),
 * Java packages ({@code consumerApiPackage}, {@code modelPackage}, per-api {@code adaptersPackage}), source types from
 * {@code x--javaType}, MapStruct mapping classification and {@link BackendApplicationProjectTemplates} by default.
 */
public class BackendApplicationAsyncApiAdaptersGenerator extends AsyncApiAdaptersGenerator {

    @DocumentedOption(description = "Applications base package")
    public String basePackage;

    @DocumentedOption(description = "Whether to generate implementations for methods annotated with @asyncapi")
    public boolean implementEventListeners = false;

    @DocumentedOption(description = "Programming style. Only imperative listener contracts are currently implemented.")
    public ProgrammingStyle style = ProgrammingStyle.imperative;

    private String currentConsumerApiPackage;
    private String currentModelPackage;

    {
        templates = new BackendApplicationProjectTemplates();
        // Defaults mirror the established multi-API Maven convention. Explicit backend options or
        // per-api config can point at any packages used by asyncapi-generator.
        consumerApiPackage = "{{basePackage}}.client.{{apiId}}.events.consumer";
        modelPackage = "{{basePackage}}.client.{{apiId}}.events.dtos";
    }

    @Override
    protected boolean isEnabled() {
        return implementEventListeners && style == ProgrammingStyle.imperative;
    }

    @Override
    protected String targetType(String inputName) {
        return layout.inboundDtosPackage + "." + inputName;
    }

    @Override
    protected String serviceType(String serviceName) {
        return layout.inboundPackage + "." + serviceName;
    }

    /** Resolves per-api Java packages: {@code adaptersPackage} (layout {@code adaptersEventsPackage}), {@code consumerApiPackage}, {@code modelPackage}. */
    @Override
    protected void customizeApiModel(Map<String, Object> api, Map<String, Object> apiConfig, Map<String, Object> apiModel) {
        String explicitAdaptersPackage = Objects.toString(apiConfig.get("adaptersPackage"), null);
        if (StringUtils.isNotBlank(explicitAdaptersPackage)) {
            ((Map<String, Object>) apiModel.get("layout")).put("adaptersEventsPackage", resolve(explicitAdaptersPackage, apiModel));
        }
        apiModel.put("consumerApiPackage", resolve(
                Objects.toString(apiConfig.getOrDefault("consumerApiPackage", consumerApiPackage), ""), apiModel));
        apiModel.put("modelPackage", resolve(
                Objects.toString(apiConfig.getOrDefault("modelPackage", modelPackage), ""), apiModel));

        // Keep the planner and templates on the same resolved packages without mutating the
        // configurable templates, which may still contain {{apiId}} for the next referenced API.
        currentConsumerApiPackage = (String) apiModel.get("consumerApiPackage");
        currentModelPackage = (String) apiModel.get("modelPackage");
    }

    @Override
    protected String consumerServiceType(String consumerServiceInterfaceName) {
        return qualify(currentConsumerApiPackage, consumerServiceInterfaceName);
    }

    /** Java type from {@code x--javaType} (asyncapi-generator naming), qualified with {@code modelPackage}. */
    @Override
    protected String sourceType(Map<String, Object> message) {
        String type = (String) message.get("x--javaType");
        return StringUtils.isBlank(type) || type.contains(".") ? type : qualify(currentModelPackage, type);
    }

    @Override
    protected String messageKey(Map<String, Object> message) {
        return Objects.toString(sourceType(message), "") + ":" + simpleType(message);
    }

    /** Adds {@code x--adapterJavaType} and {@code x--adapterHeadersType} (nested headers type of the consumer interface). */
    @Override
    protected void customizeMessage(Map<String, Object> operation, Map<String, Object> message) {
        message.put("x--adapterJavaType", sourceType(message));
        message.put("x--adapterHeadersType", qualify(currentConsumerApiPackage,
                consumerServiceInterfaceName(operation) + "." + simpleType(message) + "Headers"));
    }

    /**
     * MapStruct policy: on top of the default rules, emits a mapper only for one object message matched to exactly one
     * local bean input. All other shapes remain developer-owned compiling hooks.
     */
    @Override
    protected String classify(OperationMatch match) {
        String reason = super.classify(match);
        if (reason != null) {
            return reason;
        }
        Map<String, Object> serviceMethod = match.serviceMethods().get(0);
        String parameterType = (String) serviceMethod.get("parameter");
        boolean hasOneBeanParameter = serviceMethod.get("paramId") == null
                && StringUtils.isNotBlank(parameterType)
                && JSONPath.get(serviceMethod, "$.options.paginated") == null
                && !JSONPath.get(serviceMethod, "$.parameterIsArray", false);
        if (!hasOneBeanParameter) {
            return "the ZDL service method does not have exactly one supported parameter";
        }

        Map<String, Object> target = JSONPath.get(match.zdl(), "$.inputs['" + parameterType + "']");
        Map<String, Object> message = match.messages().get(0);
        boolean safeSource = StringUtils.isNotBlank(sourceType(message))
                && "object".equals(JSONPath.get(payloadSchema(message), "$.type"));
        boolean safeTarget = target != null
                && target.get("fields") instanceof Map<?, ?>
                && !JSONPath.get(target, "$.options.inline", false);
        if (!safeSource || !safeTarget) {
            return "the source and target types are not provably MapStruct-compatible beans";
        }
        return null;
    }

    private static String simpleType(Map<String, Object> message) {
        return Objects.toString(message.get("x--javaTypeSimpleName"), "Object");
    }

    /** {@code package.name}, or {@code name} when no package is configured. */
    private static String qualify(String namespace, String name) {
        return StringUtils.isBlank(namespace) ? name : namespace + "." + name;
    }
}
