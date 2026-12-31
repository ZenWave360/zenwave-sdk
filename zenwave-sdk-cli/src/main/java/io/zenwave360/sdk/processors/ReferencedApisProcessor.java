package io.zenwave360.sdk.processors;

import java.util.HashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.zenwave360.sdk.parsers.Model;
import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.utils.JSONPath;

/**
 * Processes the OpenAPI and AsyncAPI documents referenced from ZDL {@code apis {}} (any role) before the ZDL slots are
 * rendered, so {@code zdl.apis.<Api>.model} has {@code x--schema-name}, {@code x--original-$ref}... in every template.
 *
 * <p>The adapters generators process their documents again, with their own options: processing is idempotent. A document
 * that cannot be processed is only a warning here, as it may not be used; the generator that uses it still fails.
 */
public class ReferencedApisProcessor extends AbstractBaseProcessor {

    private final Logger log = LoggerFactory.getLogger(getClass());

    /** AsyncAPI model names, same options as {@link AsyncApiProcessor}. */
    public String modelNamePrefix = "";
    public String modelNameSuffix = "";

    public ReferencedApisProcessor() {
        this.targetProperty = "zdl";
    }

    @Override
    public Map<String, Object> process(Map<String, Object> contextModel) {
        Map<String, Object> zdl = (Map<String, Object>) contextModel.get(targetProperty);
        if (zdl == null) {
            return contextModel;
        }
        Map<String, Map<String, Object>> apis = JSONPath.get(zdl, "$.apis", Map.of());
        for (Map<String, Object> api : apis.values()) {
            Model model = ZDLParser.getReferencedApiModel(api);
            AbstractBaseProcessor processor = model != null ? processorFor(api) : null;
            if (processor == null) {
                continue;
            }
            processor.targetProperty = "api";
            try {
                processor.process(new HashMap<>(Map.of("api", model)));
            } catch (RuntimeException e) {
                log.warn("Unable to process referenced API '{}': {}", api.get("name"), e.toString());
            }
        }
        return contextModel;
    }

    private AbstractBaseProcessor processorFor(Map<String, Object> api) {
        if ("openapi".equals(api.get("type"))) {
            return new OpenApiProcessor();
        }
        if ("asyncapi".equals(api.get("type"))) {
            AsyncApiProcessor processor = new AsyncApiProcessor();
            processor.modelNamePrefix = modelNamePrefix;
            processor.modelNameSuffix = modelNameSuffix;
            return processor;
        }
        return null;
    }
}
