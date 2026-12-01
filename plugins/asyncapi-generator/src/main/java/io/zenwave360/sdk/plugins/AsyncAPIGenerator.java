package io.zenwave360.sdk.plugins;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.utils.ClassLoaderUtils;
import io.zenwave360.sdk.doc.DocumentedOption;
import io.zenwave360.sdk.generators.AbstractAsyncapiGenerator;
import io.zenwave360.sdk.options.ProgrammingStyle;
import io.zenwave360.sdk.plugins.templates.SpringCloudStreamTemplates;
import io.zenwave360.sdk.plugins.templates.AsyncAPIHandlebarsHelpers;
import io.zenwave360.sdk.plugins.templates.SpringKafkaTemplates;
import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.templating.TemplateOutput;
import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.zdl.GeneratedProjectFiles;
import org.apache.commons.lang3.StringEscapeUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static io.zenwave360.sdk.templating.OutputFormatType.JAVA;

public class AsyncAPIGenerator extends AbstractAsyncapiGenerator {

    private Logger log = LoggerFactory.getLogger(getClass());
    private final Set<Map<String, Object>> warnedKafkaKeys = Collections.newSetFromMap(new IdentityHashMap<>());

    public enum TransactionalOutboxType {
        none, modulith
    }

    @Deprecated
    public final ProgrammingStyle style = ProgrammingStyle.imperative;

    @DocumentedOption(description = "Transactional outbox type for message producers.")
    public TransactionalOutboxType transactionalOutbox = TransactionalOutboxType.none;

//    @DocumentedOption(description = "Include ApplicationEvent listener for consuming messages within the modulith.")
//    public boolean includeApplicationEventListener = false;

//    @DocumentedOption(description = "Generate only the producer interface and skip the implementation.")
//    public boolean skipProducerImplementation = false;

    @DocumentedOption(description = "Whether to expose underlying spring Message to consumers or not.")
    public boolean exposeMessage = false;

    @DocumentedOption(description = "Include support for enterprise envelop wrapping/unwrapping.")
    public boolean useEnterpriseEnvelope = false;

    @DocumentedOption(description = "AsyncAPI Message extension name for the envelop java type for wrapping/unwrapping.")
    public String envelopeJavaTypeExtensionName = "x-envelope-java-type";

    @DocumentedOption(description = "To avoid method erasure conflicts, when exposeMessage or reactive style this character will be used as separator to append message payload type to method names in consumer interfaces.")
    public String methodAndMessageSeparator = "$";

    @DocumentedOption(description = "Prefix used in to reference this component in @Component and application.yml"  )
    public String componentPrefix = "";

    @DocumentedOption(description = "Suffix used in to reference this component in @Component and application.yml")
    public String componentSuffix = "";

    @DocumentedOption(description = "Consumer object class name prefix")
    public String consumerPrefix = "";

    @DocumentedOption(description = "Consumer object class name suffix")
    public String consumerSuffix = "Consumer";

    @DocumentedOption(description = "Business/Service interface prefix")
    public String consumerServicePrefix = "I";

    @DocumentedOption(description = "Business/Service interface suffix")
    public String consumerServiceSuffix = "ConsumerService";

    @DocumentedOption(description = "AsyncAPI extension property name for runtime auto-configuration of headers.")
    public String runtimeHeadersProperty = "x-runtime-expression";

    @DocumentedOption(description = "Annotation class to mark generated code (e.g. `org.springframework.aot.generate.Generated`). When retained at runtime, this prevents code coverage tools like Jacoco from including generated classes in coverage reports.")
    public String generatedAnnotationClass;

    @DocumentedOption(description = "Templates to use for code generation.", values = {"SpringCloudStream", "SpringKafka", "FQ Class Name"})
    public String templates = "SpringCloudStream";

    @Override
    public GeneratedProjectFiles generate(Map<String, Object> contextModel) {
        warnedKafkaKeys.clear();
        return super.generate(contextModel);
    }

    @Override
    public List<TemplateOutput> processServiceOperations(Map<String, Object> contextModel,
            Map.Entry<String, List<Map<String, Object>>> operationsByTag, OperationRoleType role, Templates templates) {
        if (role.isProducer()) {
            for (var message : operationMessageValues(operationsByTag.getValue())) {
                if (kafkaKeyExpression(message) != null
                        && JSONPath.get(message, "$.headers.properties.kafka_messageKey['" + runtimeHeadersProperty + "']") != null
                        && warnedKafkaKeys.add(message)) {
                    log.warn("Using the Kafka binding key expression instead of the kafka_messageKey expression for {}", message.get("name"));
                }
            }
        }
        return super.processServiceOperations(contextModel, operationsByTag, role, templates);
    }

    public String kafkaKeyExpression(Object message) {
        return JSONPath.get(message, "$.bindings.kafka.key['" + runtimeHeadersProperty + "']");
    }

    protected Templates configureTemplates() {
        Templates templatesObject = null;
        if("SpringCloudStream".equals(templates)) {
            templatesObject = new SpringCloudStreamTemplates(this);
        }
        else if("SpringKafka".equals(templates)) {
            templatesObject = new SpringKafkaTemplates(this);
        } else {
            // Instantiate FQ class name
            try {
                templatesObject = (Templates) ClassLoaderUtils.loadClass(templates).getConstructor(AsyncAPIGenerator.class).newInstance(this);
            } catch (Exception e) {
                try {
                    templatesObject = (Templates) ClassLoaderUtils.loadClass(templates).getConstructor().newInstance();
                } catch (Exception ex) {
                    throw new RuntimeException(e);
                }
            }
        }
        try {
            MainGenerator.applyConfiguration(0, templatesObject, configuration);
            return templatesObject;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static String getApiClassName(String serviceName, OperationRoleType operationRoleType) {
        return operationRoleType != null? serviceName + operationRoleType.getServiceSuffix() : serviceName;
    }

}
