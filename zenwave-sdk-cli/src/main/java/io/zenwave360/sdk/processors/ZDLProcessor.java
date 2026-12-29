package io.zenwave360.sdk.processors;

import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.utils.Maps;
import io.zenwave360.sdk.doc.DocumentedOption;
import io.zenwave360.sdk.zdl.annotators.JMoleculesAnnotator;
import io.zenwave360.sdk.zdl.annotators.JSpecifyAnnotator;
import io.zenwave360.sdk.zdl.layouts.ProjectLayout;
import io.zenwave360.sdk.zdl.model.JavaZdlModel;
import io.zenwave360.sdk.zdl.utils.ZDLAnnotator;
import io.zenwave360.sdk.zdl.utils.ZDLCallsUtils;
import io.zenwave360.sdk.zdl.utils.ZDLFindUtils;
import org.apache.commons.lang3.Strings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.stream.Collectors;

public class ZDLProcessor extends AbstractBaseProcessor {

    public ZDLProcessor() {
        this.targetProperty = "zdl";
    }

    private Logger log = LoggerFactory.getLogger(getClass());

    @DocumentedOption(description = "Whether to add JSpecify nullability annotations to generated code")
    public boolean useJSpecify = false;

    @DocumentedOption(description = "Whether to add jMolecules DDD and architecture annotations to generated code")
    public boolean useJMolecules = false;

    /** Injected by {@code MainGenerator.applyConfiguration}, like on any other chain element. */
    public ProjectLayout layout;


    public Map<String, Object> process(Map<String, Object> contextModel) {
        Map<String, Object> zdlModel = targetProperty != null ? (Map) contextModel.get(targetProperty) : (Map) contextModel;
        if(zdlModel == null) {
            return contextModel;
        }

        processServiceName(zdlModel);
        processServiceAsyncMethods(zdlModel);
        processMethodEntity(zdlModel);
        ZDLCallsUtils.resolveCalls(zdlModel);

        contextModel = new ZDL2JDLProcessor().process(contextModel); // FIXME: why here in the middle of the process?

        List<Map<String, Object>> entities = JSONPath.get(zdlModel, "$.entities[*]");
        for (Map<String, Object> entity : entities) {
            if(JSONPath.get(entity, "options.extends") != null) {
                fillExtendsEntities(entity, zdlModel);
            }
            if(JSONPath.get(entity, "options.copy") != null) {
                fillCopyEntities(entity, zdlModel);
            }
            fillEntityRelationships(entity, zdlModel);
        }

        processCopyAnnotation(zdlModel);
        removeSkippedEvents(zdlModel);

        var zdlJavaModel = new JavaZdlModel(zdlModel);
        zdlModel.put("javaModel", zdlJavaModel);

        for (ZDLAnnotator annotator : zdlAnnotators()) {
            annotator.annotate(zdlJavaModel, zdlModel);
        }

        return contextModel;
    }

    /**
     * Annotators run here, once, so every generator downstream renders an already annotated model.
     * Contribution is idempotent, so ZDLProjectGenerator may also run its ProjectTemplates annotators.
     */
    protected List<ZDLAnnotator> zdlAnnotators() {
        var annotators = new ArrayList<ZDLAnnotator>();
        if (useJSpecify) {
            annotators.add(new JSpecifyAnnotator());
        }
        if (useJMolecules) {
            annotators.add(new JMoleculesAnnotator(JMoleculesAnnotator.architectureOf(layout)));
        }
        return annotators;
    }

    public void processMethodEntity(Map<String, Object> zdlModel) {
        var methods = JSONPath.get(zdlModel, "$.services[*].methods[*]", List.<Map>of());
        for (Map method : methods) {
            var serviceAggregates = JSONPath.get(zdlModel, "$.services." + method.get("serviceName") + ".aggregates", List.<String>of());
            var entitiesForServices = serviceAggregates.stream().map(e -> (String) JSONPath.get(zdlModel, "$.aggregates." + e + ".aggregateRoot")).toList();
            String entity = null;
            String aggregate = null;
            if(serviceAggregates.size() == 1) {
                entity = serviceAggregates.get(0);
            } else {
                var returnType = JSONPath.get(method, "$.returnType");
                // entitiesForServices holds nulls for plain @aggregate entities: a method without return type must not match them
                if(returnType != null && (serviceAggregates.contains(returnType) || entitiesForServices.contains(returnType))) {
                    entity = (String) returnType;
                } else {
                    var entityForId = JSONPath.get(method, "$.options.entityForId");
                    if(entityForId != null) {
                        entity = (String) entityForId;
                    }
                }
            }

            // check if entity is in fact and aggregate
            var aggregateRoot = (String) JSONPath.get(zdlModel, "$.aggregates." + entity + ".aggregateRoot");
            if(aggregateRoot != null) {
                aggregate = entity;
                entity = aggregateRoot;
            }
            // check if entity is the root of an aggregate and this service is for the aggregate itself
            var aggregateEntity = JSONPath.get(zdlModel, "$.aggregates[*][?(@.aggregateRoot == '" + entity + "')].name", List.<String>of());
            if(aggregateEntity.size() == 1 && serviceAggregates.contains(aggregateEntity.get(0))) {
                aggregate = aggregateEntity.get(0);
            }

            if(entity != null) {
                method.put("entity", entity);
                method.put("aggregate", aggregate);
            } else {
                if(method.get("paramId") != null) {
                    log.error("⚠️ We could not determine the 'entity' for the method {}. Please use `@entityForId(Entity)` annotation.", method.get("name"));
                }
            }
        }
    }

    public void processServiceName(Map<String, Object> zdlModel) {
        var services = JSONPath.get(zdlModel, "$.services", Map.of());
        for (Map.Entry<Object, Object> service : services.entrySet()) {
            var serviceValue = (Map<String, Object>) service.getValue();
            serviceValue.put("entityNames", serviceValue.get("aggregates"));
            var aggregates = JSONPath.get(service.getValue(), "$.aggregates", List.of());
            for (Object aggregate : aggregates) {
                if(JSONPath.get(zdlModel, "$.entities." + aggregate) != null) {
                    JSONPath.set(zdlModel, "$.entities." + aggregate + ".options.service", service.getKey());
                }
//                if(JSONPath.get(zdlModel, "$.aggregates." + aggregate) != null) {
//                    JSONPath.set(zdlModel, "$.aggregates." + aggregate + ".options.service", service.getKey());
//                }
            }
        }
    }

    public void processServiceAsyncMethods(Map<String, Object> zdlModel) {
        var asyncMethods = JSONPath.get(zdlModel, "$.services[*].methods[*][?(@.options.async)]", List.<Map>of());
        for (Map asyncMethod : asyncMethods) {
            Map service = JSONPath.get(zdlModel, "$.services." + asyncMethod.get("serviceName"));
            var syncMethodName = asyncMethod.get("name") + "Sync";
            if(JSONPath.get(service, "$.methods." + syncMethodName) == null) {
                var syncMethod = Maps.copy(asyncMethod);
                syncMethod.put("name", syncMethodName);
                ((Map)syncMethod.get("options")).remove("async");
                ((List)syncMethod.get("optionsList")).removeIf(o -> "async".equals(((Map)o).get("name")));
                ((Map)service.get("methods")).put(syncMethodName, syncMethod);
            } else {
                log.error("Error Processing @async({}) in {}. Method {} already defined.", asyncMethod.get("name"), asyncMethod.get("serviceName"), syncMethodName);
            }
        }
    }

    public void processCopyAnnotation(Map<String, Object> zdlModel) {
        var allEntities = new HashMap<>();
        allEntities.putAll(JSONPath.get(zdlModel, "$.allEntitiesAndEnums"));
        allEntities.putAll(JSONPath.get(zdlModel, "$.events"));
        var entitiesToPopulate = new ArrayList<Map>();
        entitiesToPopulate.addAll(JSONPath.get(zdlModel, "$.allEntitiesAndEnums[*][?(@.options.copy)]"));
        entitiesToPopulate.addAll(JSONPath.get(zdlModel, "$.events[*][?(@.options.copy)]"));
        for (var entity : entitiesToPopulate) {
            var toCopyName = JSONPath.get(entity, "$.options.copy");
            var entityToCopy = JSONPath.get(allEntities, "$." + toCopyName);
            if(entityToCopy == null) {
                log.error("Error Processing @copy({}) in {} {}", toCopyName, JSONPath.get(entity, "$.type"), JSONPath.get(entity, "$.name"));
                continue;
            }
            var fieldsToCopy = JSONPath.get(entityToCopy, "$.fields", Map.of());
            var entityFields = JSONPath.get(entity, "$.fields", Map.of());

            var copiedFields = new LinkedHashMap<>();
            copiedFields.putAll(fieldsToCopy);
            copiedFields.putAll(entityFields);

            entityFields.clear();
            entityFields.putAll(copiedFields);
        }
    }

    /**
     * Events with {@code @skip} do not exist for the generators: they are not in {@code zdl.events} nor in the
     * {@code withEvents} of methods and aggregate commands, so no class, publisher method, mapper, message or schema.
     * They can still be the base of others: call it after {@code @copy} is processed.
     */
    protected void removeSkippedEvents(Map<String, Object> zdlModel) {
        Map<String, Object> events = JSONPath.get(zdlModel, "$.events", Map.of());
        var skipped = events.keySet().stream().filter(name -> ZDLFindUtils.isSkipped((Map) events.get(name))).collect(Collectors.toSet());
        if (skipped.isEmpty()) {
            return;
        }
        events.keySet().removeAll(skipped);

        var methods = new ArrayList<Map<String, Object>>();
        methods.addAll(JSONPath.get(zdlModel, "$.services[*].methods[*]", List.of()));
        methods.addAll(JSONPath.get(zdlModel, "$.aggregates[*].commands[*]", List.of()));
        for (var method : methods) {
            var skippedInMethod = ZDLFindUtils.methodEventsFlatList(method).stream().filter(skipped::contains).toList();
            if (skippedInMethod.isEmpty()) {
                continue;
            }
            log.warn("{} emits events with @skip, they are not generated: {}", method.get("name"), String.join(", ", skippedInMethod));
            var withEvents = new ArrayList<Object>();
            for (Object event : (List<?>) method.get("withEvents")) {
                if (event instanceof List<?> alternatives) {
                    var remaining = alternatives.stream().filter(name -> !skipped.contains(name)).toList();
                    if (!remaining.isEmpty()) {
                        withEvents.add(remaining);
                    }
                } else if (!skipped.contains(event)) {
                    withEvents.add(event);
                }
            }
            method.put("withEvents", withEvents);
        }
    }

    protected void fillExtendsEntities(Map<String, Object> entity, Map<String, Object> zdlModel) {
        String superClassName = JSONPath.get(entity, "options.extends");
        JSONPath.set(zdlModel, "$.entities['" + superClassName + "'].options.isSuperClass", true);
        boolean isExtendsAuditing = JSONPath.get(zdlModel, "$.entities['" + superClassName + "'].options.auditing") != null;
        if(isExtendsAuditing) {
            JSONPath.set(entity, "options.extendsAuditing", true);
        }
    }

    protected void fillCopyEntities(Map<String, Object> entity, Map<String, Object> zdlModel) {
        String entityName = JSONPath.get(entity, "name");
        String superClassName = JSONPath.get(entity, "options.copy");
        Map<String, Object> superClass = JSONPath.get(zdlModel, "$.entities['" + superClassName + "']");
        if(superClass != null) {
            Map<String, Map> fields = JSONPath.get(entity, "$.fields");
            Map<String, Map> superClassFields = JSONPath.get(superClass, "$.fields");
            for (var fieldEntry : superClassFields.entrySet()) {
                if(!fields.containsKey(fieldEntry.getKey())) {
                    fields.put(fieldEntry.getKey(), fieldEntry.getValue());
                }
            }
        }
    }

    protected void fillEntityRelationships(Map entity, Map zdlModel) {
        String entityName = (String) entity.get("name");
        List<Map> relationships = JSONPath.get(zdlModel, "$.relationships[*][*][?(@.from == '" + entityName + "' || @.to == '" + entityName + "')]");
        entity.put("relationships", relationships.stream().map(r -> buildRelationship(entityName, r)).collect(Collectors.toList()));
    }

    protected Map buildRelationship(String entityName, Map relationship) {
        Map relationshipMap = Maps.of("type", relationship.get("type"), "_relationship", relationship);
        var from = relationship.get("from");
        var to = relationship.get("to");
        var isMapsIdLegacy = JSONPath.get(relationship, "toOptions.Id", false);
        var isMapsId = JSONPath.get(relationship, "toOptions.MapsId", false);
        if (from.equals(entityName)) {
            relationshipMap.put("entityName", from);
            relationshipMap.put("otherEntityName", to);
            relationshipMap.put("ownerSide", true);
            relationshipMap.put("options", relationship.get("fromOptions"));
            relationshipMap.put("validations", relationship.get("fromValidations"));
            relationshipMap.put("isMapsIdParent", isMapsId || isMapsIdLegacy);
            relationshipMap.put("isCollection", relationship.get("type").toString().endsWith("Many"));
            if(relationship.get("injectedFieldInFrom") != null) {
                var fillInjectedFieldInFrom = Strings.CS.replace((String) relationship.get("injectedFieldInFrom"), ")","").split("\\(");
                relationshipMap.put("fieldName", fillInjectedFieldInFrom[0]);
                relationshipMap.put("required", relationship.getOrDefault("isInjectedFieldInFromRequired", false));
            }
            if(relationship.get("injectedFieldInTo") != null) {
                var fillInjectedFieldInFrom = Strings.CS.replace((String) relationship.get("injectedFieldInTo"), ")","").split("\\(");
                relationshipMap.put("otherEntityFieldName", fillInjectedFieldInFrom[0]);
            }
        } else {
            relationshipMap.put("entityName", to);
            relationshipMap.put("otherEntityName", from);
            relationshipMap.put("ownerSide", false);
            relationshipMap.put("options", relationship.get("toOptions"));
            relationshipMap.put("validations", relationship.get("toValidations"));
            relationshipMap.put("mapsId", isMapsId);
            relationshipMap.put("isCollection", relationship.get("type").toString().startsWith("Many"));
            if(relationship.get("injectedFieldInTo") != null) {
                var fillInjectedFieldInFrom = Strings.CS.replace((String) relationship.get("injectedFieldInTo"), ")","").split("\\(");
                relationshipMap.put("fieldName", fillInjectedFieldInFrom[0]);
                relationshipMap.put("required", relationship.getOrDefault("isInjectedFieldInToRequired", false));
            }
            if(relationship.get("injectedFieldInFrom") != null) {
                var fillInjectedFieldInFrom = Strings.CS.replace((String) relationship.get("injectedFieldInFrom"), ")","").split("\\(");
                relationshipMap.put("otherEntityFieldName", fillInjectedFieldInFrom[0]);
            }
        }
        return relationshipMap;
    }
}
