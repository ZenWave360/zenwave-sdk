package io.zenwave360.sdk.plugins.templates;

import com.github.jknack.handlebars.Options;
import io.zenwave360.sdk.plugins.AsyncAPIGenerator;
import io.zenwave360.sdk.options.ProgrammingStyle;
import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.utils.NamingUtils;
import org.apache.commons.lang3.StringEscapeUtils;

import java.util.*;
import java.util.stream.Collectors;

public class AsyncAPIHandlebarsHelpers {

    private final AsyncAPIGenerator generator;

    public AsyncAPIHandlebarsHelpers(AsyncAPIGenerator generator) {
        this.generator = generator;
    }

    public List<String> channelNames(List<Map<String, Object>> operations, Options options) {
        var channelNames = JSONPath.get(operations, "$[*].x--channel", List.<String>of());
        return new ArrayList<>(new HashSet<>(channelNames));
    }

    public Object producerInterfaceName(String serviceName, Options options) {
        AsyncAPIGenerator.OperationRoleType operationRoleType = options.param(0);
        return AsyncAPIGenerator.getApiClassName(serviceName, operationRoleType);
    }

    public Object producerClassName(String serviceName, Options options) {
        AsyncAPIGenerator.OperationRoleType operationRoleType = options.param(0);
        return "Default" + AsyncAPIGenerator.getApiClassName(serviceName, operationRoleType);
    }

    public Object producerInMemoryName(String serviceName, Options options) {
        AsyncAPIGenerator.OperationRoleType operationRoleType = options.param(0);
        return "InMemory" + AsyncAPIGenerator.getApiClassName(serviceName, operationRoleType);
    }

    public Object consumerName(Object context, Options options) {
        return String.format("%s%s%s", generator.consumerPrefix, context, generator.consumerSuffix);
    }

    public Object messageType(List<Map<String, Object>> operations, Options options) {
        List<Map<String, Object>> messages = generator.operationMessageValues(operations);
        List<String> messageTypes = JSONPath.get(messages, "$[*].x--javaType");
        List<String> envelopTypes = JSONPath.get(messages, "$[*]." + generator.envelopeJavaTypeExtensionName);
        List<String> operationEnvelop = JSONPath.get(operations, "$[*]." + generator.envelopeJavaTypeExtensionName);
        if(operationEnvelop != null && !operationEnvelop.isEmpty()) {
            envelopTypes.addAll(operationEnvelop);
        }
        if(generator.useEnterpriseEnvelope && !envelopTypes.isEmpty()) {
            return envelopTypes.size() == 1 ? envelopTypes.get(0) : "Object";
        }
        return messageTypes.size() == 1 ? messageTypes.get(0) : "Object";
    }

    public Object hasEnterpriseEnvelope(Object operation, Options options) {
        List<String> envelopTypes = JSONPath.get(generator.operationMessageValues(operation), "$[*]." + generator.envelopeJavaTypeExtensionName);
        var arrayPrefix = operation instanceof List? "$[*]." : "$.";
        Object operationEnvelop = JSONPath.get(operation, arrayPrefix + generator.envelopeJavaTypeExtensionName);
        if(operationEnvelop instanceof String) {
            envelopTypes.add((String) operationEnvelop);
        }
        if(operationEnvelop instanceof List) {
            envelopTypes.addAll((List) operationEnvelop);
        }
        return generator.useEnterpriseEnvelope && !envelopTypes.isEmpty();
    }

    public Object consumerServiceInterfaceName(Object context, Options options) {
        return String.format("%s%s%s", generator.consumerServicePrefix, context, generator.consumerServiceSuffix);
    }

    public Object consumerServiceName(Object context, Options options) {
        return String.format("%s%s", context, generator.consumerServiceSuffix);
    }

    public Object testDoubleName(Object context, Options options) {
        return String.format("%s%s%s", context, generator.consumerServiceSuffix, "TestDouble");
    }

    public Object methodSuffix(Object context, Options options) {
        boolean doExposeMessage = "true".equals(String.valueOf(options.hash.get("exposeMessage")));
        boolean isProducer = "true".equals(String.valueOf(options.hash.get("producer")));
        if (doExposeMessage || generator.exposeMessage || generator.style == ProgrammingStyle.reactive) {
            int messagesCount = generator.operationMessageValues(options.param(0)).size();
            if (messagesCount > 1) {
                String messageJavaType = JSONPath.get(context, "$.x--javaTypeSimpleName");
                return String.format("%s%s", generator.methodAndMessageSeparator, messageJavaType);
            }
        }
        return null;
    }

    public Object hasRuntimeHeaders(Object context, Options options) {
        List<Map<String, Object>> messages = generator.operationMessageValues(context);
        if (messages.isEmpty()) {
            return context instanceof Map<?, ?> && !runtimeExpressions(context).isEmpty();
        }
        return messages.stream().anyMatch(message -> !runtimeExpressions(message).isEmpty());
    }

    public Object runtimeHeadersMap(Object message, Options options) {
        return runtimeExpressions(message).entrySet().stream()
                .map(entry -> "java.util.Map.entry(\"" + StringEscapeUtils.escapeJava(entry.getKey())
                        + "\", \"" + StringEscapeUtils.escapeJava(entry.getValue()) + "\")")
                .collect(Collectors.joining(", "));
    }

    public boolean canGenerateKafkaKeySetter(Object message, Options options) {
        if (JSONPath.get(message, "$.bindings.kafka.key") == null) {
            return false;
        }
        Map<String, Object> headers = JSONPath.get(message, "$.headers.properties", Map.of());
        return headers.keySet().stream().map(NamingUtils::asInstanceName).noneMatch("withKafkaKey"::equals);
    }

    public boolean hasStringKafkaKeyExpression(Object message, Options options) {
        return generator.kafkaKeyExpression(message) != null && "string".equals(JSONPath.get(message, "$.bindings.kafka.key.type"));
    }

    private Map<String, String> runtimeExpressions(Object message) {
        var expressions = new LinkedHashMap<String, String>();
        Map<String, Map<String, Object>> headers = JSONPath.get(message, "$.headers.properties", Map.of());
        headers.forEach((name, schema) -> {
            if (schema.get(generator.runtimeHeadersProperty) instanceof String expression) {
                expressions.put(name, expression);
            }
        });
        String keyExpression = generator.kafkaKeyExpression(message);
        if (keyExpression != null) {
            expressions.put("kafka_messageKey", keyExpression);
        }
        return expressions;
    }

    public Object propertyType(Object context, Options options) {
        Map property = (Map) context;
        String type = (String) property.get("type");
        String format = (String) property.get("format");
        if ("date".equals(format)) {
            return "LocalDate";
        }
        if ("date-time".equals(format)) {
            return "Instant";
        }
        if ("integer".equals(type) && "int32".equals(format)) {
            return "Integer";
        }
        if ("integer".equals(type) && "int64".equals(format)) {
            return "Long";
        }
        if ("number".equals(type)) {
            return "BigDecimal";
        }
        if ("boolean".equals(type)) {
            return "Boolean";
        }
        if("string".equals(type)) {
            return "String";
        }
        return "Object";
    }

    public Object headerPropertyTypeImports(Object messages, Options options) {
        return collectHeaderPropertyTypeImports(messages);
    }

    private static Set<String> collectHeaderPropertyTypeImports(Object messages) {
        Set<String> imports = new TreeSet<>();
        Collection messageValues = messages instanceof Map ? ((Map) messages).values() : messages instanceof Collection ? (Collection) messages : List.of();
        for (Object message : messageValues) {
            List<Map> headers = JSONPath.get(message, "$.headers.properties[*]", Collections.emptyList());
            for (Map header : headers) {
                String type = (String) header.get("type");
                String format = (String) header.get("format");
                if ("date".equals(format)) {
                    imports.add("java.time.LocalDate");
                }
                if ("date-time".equals(format)) {
                    imports.add("java.time.Instant");
                }
                if ("number".equals(type)) {
                    imports.add("java.math.BigDecimal");
                }
            }
        }
        return imports;
    }

    public void registerHelpers(HandlebarsEngine handlebarsEngine) {
        handlebarsEngine.getHandlebars().registerHelper("producerInterfaceName", (serviceName, options) -> {
            AsyncAPIGenerator.OperationRoleType operationRoleType = options.param(0);
            return AsyncAPIGenerator.getApiClassName((String) serviceName, operationRoleType);
        });

        handlebarsEngine.getHandlebars().registerHelper("producerClassName", (serviceName, options) -> {
            AsyncAPIGenerator.OperationRoleType operationRoleType = options.param(0);
            return "Default" + AsyncAPIGenerator.getApiClassName((String) serviceName, operationRoleType);
        });

        handlebarsEngine.getHandlebars().registerHelper("producerInMemoryName", (serviceName, options) -> {
            AsyncAPIGenerator.OperationRoleType operationRoleType = options.param(0);
            return "InMemory" + AsyncAPIGenerator.getApiClassName((String) serviceName, operationRoleType);
        });

        handlebarsEngine.getHandlebars().registerHelper("consumerName", (context, options) -> {
            return String.format("%s%s%s", generator.consumerPrefix, context, generator.consumerSuffix);
        });

        handlebarsEngine.getHandlebars().registerHelper("messageType", (operation, options) -> {
            List<Map<String, Object>> messages = generator.operationMessageValues(operation);
            List<String> messageTypes = JSONPath.get(messages, "$[*].x--javaType");
            List<String> envelopTypes = JSONPath.get(messages, "$[*]." + generator.envelopeJavaTypeExtensionName);
            String operationEnvelop = JSONPath.get(operation, "$." + generator.envelopeJavaTypeExtensionName);
            if(operationEnvelop != null) {
                envelopTypes.add(operationEnvelop);
            }
            if(generator.useEnterpriseEnvelope && !envelopTypes.isEmpty()) {
                return envelopTypes.size() == 1 ? envelopTypes.get(0) : "Object";
            }
            return messageTypes.size() == 1 ? messageTypes.get(0) : "Object";
        });

        handlebarsEngine.getHandlebars().registerHelper("hasEnterpriseEnvelope", (operation, options) -> {
            List<String> envelopTypes = JSONPath.get(generator.operationMessageValues(operation), "$[*]." + generator.envelopeJavaTypeExtensionName);
            String operationEnvelop = JSONPath.get(operation, "$." + generator.envelopeJavaTypeExtensionName);
            if(operationEnvelop != null) {
                envelopTypes.add(operationEnvelop);
            }
            return generator.useEnterpriseEnvelope && !envelopTypes.isEmpty();
        });

        handlebarsEngine.getHandlebars().registerHelper("consumerServiceInterfaceName", (context, options) -> {
            return String.format("%s%s%s", generator.consumerServicePrefix, context, generator.consumerServiceSuffix);
        });

        handlebarsEngine.getHandlebars().registerHelper("consumerServiceName", (context, options) -> {
            return String.format("%s%s", context, generator.consumerServiceSuffix);
        });

        handlebarsEngine.getHandlebars().registerHelper("testDoubleName", (context, options) -> {
            return String.format("%s%s%s", context, generator.consumerServiceSuffix, "TestDouble");
        });

        handlebarsEngine.getHandlebars().registerHelper("methodSuffix", (context, options) -> {
            boolean doExposeMessage = "true".equals(String.valueOf(options.hash.get("exposeMessage")));
            boolean isProducer = "true".equals(String.valueOf(options.hash.get("producer")));
            if (doExposeMessage || generator.exposeMessage || generator.style == ProgrammingStyle.reactive) {
                int messagesCount = generator.operationMessageValues(options.param(0)).size();
                if (messagesCount > 1) {
                    String messageJavaType = JSONPath.get(context, "$.x--javaTypeSimpleName");
                    return String.format("%s%s", generator.methodAndMessageSeparator, messageJavaType);
                }
            }
            return null;
        });

        handlebarsEngine.getHandlebars().registerHelper("hasRuntimeHeaders", this::hasRuntimeHeaders);
        handlebarsEngine.getHandlebars().registerHelper("runtimeHeadersMap", this::runtimeHeadersMap);
        handlebarsEngine.getHandlebars().registerHelper("canGenerateKafkaKeySetter", this::canGenerateKafkaKeySetter);
        handlebarsEngine.getHandlebars().registerHelper("hasStringKafkaKeyExpression", this::hasStringKafkaKeyExpression);

        handlebarsEngine.getHandlebars().registerHelper("propertyType", (context, options) -> {
            Map property = (Map) context;
            String type = (String) property.get("type");
            String format = (String) property.get("format");
            if ("date".equals(format)) {
                return "LocalDate";
            }
            if ("date-time".equals(format)) {
                return "Instant";
            }
            if ("integer".equals(type) && "int32".equals(format)) {
                return "Integer";
            }
            if ("integer".equals(type) && "int64".equals(format)) {
                return "Long";
            }
            if ("number".equals(type)) {
                return "BigDecimal";
            }
            if ("boolean".equals(type)) {
                return "Boolean";
            }
            if("string".equals(type)) {
                return "String";
            }
            return "Object";
        });

        handlebarsEngine.getHandlebars().registerHelper("headerPropertyTypeImports", (messages, options) -> {
            return collectHeaderPropertyTypeImports(messages);
        });
    }
}
