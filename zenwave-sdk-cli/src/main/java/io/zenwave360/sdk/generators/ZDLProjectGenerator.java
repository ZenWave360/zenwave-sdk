package io.zenwave360.sdk.generators;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.zenwave360.sdk.templating.TemplateInput;
import io.zenwave360.sdk.templating.TemplateOutput;
import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.zdl.GeneratedProjectFiles;
import io.zenwave360.sdk.zdl.ProjectTemplates;
import io.zenwave360.sdk.zdl.layouts.ProjectLayout;
import io.zenwave360.sdk.zdl.model.JavaZdlModel;
import io.zenwave360.sdk.zdl.utils.ZDLAnnotator;
import io.zenwave360.sdk.zdl.utils.ZDLCommandResultUtils;
import io.zenwave360.sdk.zdl.utils.ZDLFindUtils;
import io.zenwave360.sdk.zdl.utils.ZDLListenerUtils;
import io.zenwave360.sdk.utils.Maps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.stream.Collectors;

public class ZDLProjectGenerator extends AbstractZDLGenerator {

    private static final Logger log = LoggerFactory.getLogger(ZDLProjectGenerator.class);

    public String sourceProperty = "zdl";

    public ProjectLayout layout;
    public ProjectTemplates templates;

    /**
     * Backwards-compatible alias to the inherited {@link Generator#additionalProperties} map. Kept so templates that
     * still reference {@code {{options.*}}} keep working; the single {@code @JsonAnySetter} now lives in {@link Generator}.
     * Relies on superclass field initializers running before this one, so both names share the same map instance.
     * {@code @JsonIgnore} keeps a literal {@code options} option from rebinding the reference and breaking the alias.
     */
    @JsonIgnore
    public Map<String, Object> options = additionalProperties;

    protected Map<String, Object> getZDLModel(Map<String, Object> contextModel) {
        return (Map) contextModel.get(sourceProperty);
    }

    /**
     * Entities owning an enum: entities with a field (directly) of the enum type, plus aggregate roots
     * (from {@code zdl.aggregates[*].aggregateRoot}) that transitively reach one of those entities through field types.
     * Order follows entity declaration order; empty if unused.
     */
    protected List<Map<String, Object>> enumOwners(Map<String, Object> apiModel, Map<String, Map<String, Object>> entities, String enumName) {
        Set<String> owners = new HashSet<>();
        for (var entity : entities.values()) {
            if (entityFieldTypes(entity).contains(enumName)) {
                owners.add((String) entity.get("name"));
            }
        }
        if (!owners.isEmpty()) {
            Map<String, Map<String, Object>> aggregates = JSONPath.get(apiModel, "$.aggregates", Collections.emptyMap());
            for (var aggregate : aggregates.values()) {
                var root = (String) aggregate.get("aggregateRoot");
                if (root != null && entities.containsKey(root)) {
                    Set<String> reachable = new HashSet<>();
                    collectReachable(entities, root, reachable);
                    if (reachable.stream().anyMatch(owners::contains)) {
                        owners.add(root);
                    }
                }
            }
        }
        return entities.values().stream().filter(e -> owners.contains((String) e.get("name"))).collect(Collectors.toList());
    }

    private void collectReachable(Map<String, Map<String, Object>> entities, String name, Set<String> visited) {
        if (!visited.add(name) || !entities.containsKey(name)) {
            return;
        }
        for (String type : entityFieldTypes(entities.get(name))) {
            collectReachable(entities, type, visited);
        }
    }

    private Set<String> entityFieldTypes(Map<String, Object> entity) {
        Set<String> types = new HashSet<>();
        Object fields = entity.get("fields");
        Collection<Object> fieldList = fields instanceof Map<?, ?> m ? (Collection) m.values() : fields instanceof Collection<?> c ? (Collection) c : List.of();
        for (Object field : fieldList) {
            if (field instanceof Map<?, ?> f && f.get("type") instanceof String type) {
                types.add(type);
            }
        }
        return types;
    }

    @Override
    public GeneratedProjectFiles generate(Map<String, Object> contextModel) {
        var generatedProjectFiles = generateProjectFiles(contextModel);
        for (TemplateOutput templateOutput : generatedProjectFiles.getAllTemplateOutputs()) {
            var processedTemplateOutput = getTemplateEngine().processTemplate(templateOutput.getContext(), templateOutput.getTemplateInput());
            templateOutput.merge(processedTemplateOutput);
        }
        return generatedProjectFiles;
    }

    public GeneratedProjectFiles generateProjectFiles(Map<String, Object> contextModel) {
        var generatedProjectFiles = new GeneratedProjectFiles();
        var apiModel = getZDLModel(contextModel);

        for (ZDLAnnotator zdlAnnotator : templates.getZDLAnnotators()) {
            zdlAnnotator.annotate((JavaZdlModel) apiModel.get("javaModel"), apiModel);
        }

        Map<String, Map<String, Object>> aggregates = (Map) apiModel.get("aggregates");
        Set<Map<String, Object>> domainEvents = new LinkedHashSet<>();
        for (Map<String, Object> aggregate : aggregates.values()) {
            for (TemplateInput template : templates.aggregateTemplates) {
                generatedProjectFiles.aggregates.addAll((String) aggregate.get("name"), generateTemplateOutput(contextModel, template, Map.of("aggregate", aggregate)));
            }
            var events = ZDLFindUtils.aggregateEvents(aggregate);
            for (String eventName : events) {
                var event = JSONPath.get(apiModel, "$.events." + eventName);
                if(event != null) {
                    domainEvents.add((Map<String, Object>) event);
                }
            }
        }

        // @asyncapi payload DTOs are generated from the AsyncAPI contract by asyncapi-generator.
        domainEvents.addAll((List) JSONPath.get(apiModel, "$.events[*][?(!@.options.asyncapi && !@.options.embedded)]", List.of()));
        // include all events referenced by fields
        JSONPath.get(new ArrayList(domainEvents), "$..fields[*].type", List.of()).stream()
                .map(type -> (Map) JSONPath.get(apiModel, "$.events." + type))
                .filter(Objects::nonNull)
                .forEach(domainEvents::add);

        for (Map<String, Object> domainEvent : domainEvents) {
            for (TemplateInput template : templates.domainEventsTemplates) {
                generatedProjectFiles.domainEvents.addAll((String) domainEvent.get("name"), generateTemplateOutput(contextModel, template, Map.of("event", domainEvent)));
            }
        }


        Map<String, Map<String, Object>> entities = (Map) apiModel.get("entities");
        for (Map<String, Object> entity : entities.values()) {
//            if (!isGenerateEntity(entity)) {
//                continue;
//            }
            for (TemplateInput template : templates.entityTemplates) {
                generatedProjectFiles.entities.addAll((String) entity.get("name"), generateTemplateOutput(contextModel, template, Map.of("entity", entity)));
            }
        }

        Map<String, Map<String, Object>> enums = JSONPath.get(apiModel, "$.enums");
        for (Map<String, Object> enumValue : enums.values()) {
//            if (!isGenerateEntity(enumValue)) {
//                continue;
//            }
            var comment = enumValue.get("comment");
            var isInputEnum = JSONPath.get(enumValue, "$.options.input", false);
            var isEventEnum = JSONPath.get(enumValue, "$.options.event", false);
            if (isInputEnum) {
                for (TemplateInput template : templates.inputEnumTemplates) {
                    generatedProjectFiles.inputEnums.addAll((String) enumValue.get("name"), generateTemplateOutput(contextModel, template, Map.of("enum", enumValue, "aggregates", enumOwners(apiModel, entities, (String) enumValue.get("name")))));
                }
            } else if (isEventEnum) {
                for (TemplateInput template : templates.eventEnumTemplates) {
                    generatedProjectFiles.eventEnums.addAll((String) enumValue.get("name"), generateTemplateOutput(contextModel, template, Map.of("enum", enumValue, "aggregates", enumOwners(apiModel, entities, (String) enumValue.get("name")))));
                }
            } else {
                for (TemplateInput template : templates.enumTemplates) {
                    generatedProjectFiles.enums.addAll((String) enumValue.get("name"), generateTemplateOutput(contextModel, template, Map.of("enum", enumValue, "aggregates", enumOwners(apiModel, entities, (String) enumValue.get("name")))));
                }
            }
        }

        List<Map<String, Object>> inputs = notSkipped(JSONPath.get(apiModel, "$.inputs[*]", Collections.emptyList()));
        for (Map<String, Object> input : inputs) {
            for (TemplateInput template : templates.inputTemplates) {
                generatedProjectFiles.inputs.addAll((String) input.get("name"), generateTemplateOutput(contextModel, template, Map.of("entity", input)));
            }
        }
        List<Map<String, Object>> outputs = notSkipped(JSONPath.get(apiModel, "$.outputs[*]", Collections.emptyList()));
        for (Map<String, Object> output : outputs) {
            for (TemplateInput template : templates.outputTemplates) {
                generatedProjectFiles.outputs.addAll((String) output.get("name"), generateTemplateOutput(contextModel, template, Map.of("entity", output)));
            }
        }

        // include all internal root events (skip @asyncapi events)
        var eventNames = new HashSet(JSONPath.get(apiModel, "$.services[*].methods[*].withEvents[*]", List.of()));
        var flatEventNames = new ArrayList<String>();
        for (var eventName : eventNames) {
            if (eventName instanceof List eventNamesList) {
                flatEventNames.addAll(eventNamesList);
            } else {
                flatEventNames.add((String) eventName);
            }
        }
        var allExternalEvents = new ArrayList<Map<String, Object>>();
        for (Object eventName : flatEventNames) {
            var event = JSONPath.get(apiModel, "$.events." + eventName);
            if(event != null && JSONPath.get(event, "$.options.asyncapi") == null) {
                allExternalEvents.add((Map<String, Object>) event);
            }
        }

        Map<String, Map<String, Object>> services = JSONPath.get(apiModel, "$.services", Collections.emptyMap());
        List<Map<String, Object>> servicesList = new ArrayList<>();
        for (Map<String, Object> service : services.values()) {
            String serviceName = ((String) service.get("name"));
            List<Map<String, Object>> entitiesByService = getEntitiesByService(service, apiModel);
            service.put("entities", entitiesByService);
//            boolean isGenerateService = entitiesByService.stream().anyMatch(entity -> isGenerateEntity(entity));
//            if (!isGenerateService) {
//                continue;
//            }
            servicesList.add(service);
            for (TemplateInput template : templates.serviceTemplates) {
                generatedProjectFiles.services.addAll(serviceName, generateTemplateOutput(contextModel, template, Map.of("service", service, "entities", entitiesByService)));
            }
        }

        // spec:dsl-kotlin/command-outcomes#co-r12: one exception per distinct error
        for (Map<String, Object> error : ZDLCommandResultUtils.findAllErrors(apiModel)) {
            for (TemplateInput template : templates.errorTemplates) {
                generatedProjectFiles.errors.addAll((String) error.get("name"), generateTemplateOutput(contextModel, template, Map.of("error", error)));
            }
        }

        if(!entities.isEmpty()) {
            for (TemplateInput template : templates.allEntitiesTemplates) {
                generatedProjectFiles.allEntities.addAll(generateTemplateOutput(contextModel, template, Map.of("entities", new ArrayList(entities.values()))));
            }
        }
        if(!domainEvents.isEmpty()) {
            for (TemplateInput template : templates.allDomainEventsTemplates) {
                generatedProjectFiles.allDomainEvents.addAll(generateTemplateOutput(contextModel, template, Map.of("events", domainEvents.stream().toList())));
            }
        }
        if(!enums.isEmpty()) {
            for (TemplateInput template : templates.allEnumsTemplates) {
                generatedProjectFiles.allEnums.addAll(generateTemplateOutput(contextModel, template, Map.of("enums", new ArrayList(enums.values()))));
            }
        }
        if(!inputs.isEmpty()) {
            for (TemplateInput template : templates.allInputsTemplates) {
                generatedProjectFiles.allInputs.addAll(generateTemplateOutput(contextModel, template, Map.of("inputs", inputs)));
            }
        }
        if(!outputs.isEmpty()) {
            for (TemplateInput template : templates.allOutputsTemplates) {
                generatedProjectFiles.allOutputs.addAll(generateTemplateOutput(contextModel, template, Map.of("outputs", outputs)));
            }
        }
        if(!servicesList.isEmpty()) {
            for (TemplateInput template : templates.allServicesTemplates) {
                generatedProjectFiles.allServices.addAll(generateTemplateOutput(contextModel, template, Map.of("services", servicesList, "entities", new ArrayList(entities.values()))));
            }
        }
        if(!allExternalEvents.isEmpty()) {
            for (TemplateInput template : templates.allExternalEventsTemplates) {
                generatedProjectFiles.allExternalEvents.addAll(generateTemplateOutput(contextModel, template, Map.of("events", allExternalEvents)));
            }
        }


        // @listener groups: one per referenced zdl api, one per service for same-module bindings.
        // Resolved only when the plugin registered listener templates, so other generators never pay
        // the resolution/validation cost.
        boolean hasListenerTemplates = !templates.listenersByApiTemplates.isEmpty() || !templates.listenerTemplates.isEmpty();
        if (hasListenerTemplates && !templates.shouldGenerateListeners()) {
            warnListenersNotGenerated(apiModel);
        }
        if (templates.shouldGenerateListeners() && hasListenerTemplates) {
            for (Map<String, Object> listenerGroup : ZDLListenerUtils.listenerGroups(
                    apiModel, referencedModuleOptions())) {
                Map<String, Object> listenerTemplateModel = new LinkedHashMap<>();
                listenerTemplateModel.put("listenerGroup", listenerGroup);
                String apiId = (String) listenerGroup.get("apiId");
                if (configuration != null && apiId != null && !apiId.isBlank()) {
                    Map<String, Object> layoutOptions = Maps.copy(configuration.getOptions());
                    layoutOptions.put("apiId", apiId);
                    ProjectLayout listenerLayout = configuration.layout.processedLayout(layoutOptions);
                    listenerTemplateModel.put("apiId", apiId);
                    listenerTemplateModel.put("layout", listenerLayout.asMap());
                }
                for (TemplateInput template : templates.listenersByApiTemplates) {
                    generatedProjectFiles.listeners.addAll((String) listenerGroup.get("name"),
                            generateTemplateOutput(contextModel, template, listenerTemplateModel));
                }
                // one render per @listener binding (e.g. one handler file per consumed event)
                if (!templates.listenerTemplates.isEmpty()) {
                    for (Map<String, Object> binding : (List<Map<String, Object>>) listenerGroup.get("bindings")) {
                        Map<String, Object> listenerModel = new LinkedHashMap<>(listenerTemplateModel);
                        listenerModel.put("listener", binding);
                        for (TemplateInput template : templates.listenerTemplates) {
                            generatedProjectFiles.listeners.addAll((String) listenerGroup.get("name"),
                                    generateTemplateOutput(contextModel, template, listenerModel));
                        }
                    }
                }
            }
        }

        for (TemplateInput template : templates.singleTemplates) {
            generatedProjectFiles.singleFiles.addAll(generateTemplateOutput(contextModel, template, Collections.emptyMap()));
        }

        return generatedProjectFiles;
    }

    /** Options to resolve the layout of a module referenced by this one, see {@link ZDLListenerUtils#referencedModuleLayout}. */
    public Map<String, Object> referencedModuleOptions() {
        Map<String, Object> options = new LinkedHashMap<>(asConfigurationMap());
        // A processed layout here belongs to the consuming module. Keep only the raw CLI layout
        // overrides; the referenced ZDL selects and processes its own ProjectLayout.
        options.remove("layout");
        if (configuration != null) {
            Maps.deepMerge(options, Maps.copy(configuration.getOptions()));
        }
        return options;
    }

    /** Inputs and outputs with {@code @skip} stay in the ZDL model but no template is rendered for them. */
    private static List<Map<String, Object>> notSkipped(List<Map<String, Object>> entities) {
        return entities.stream().filter(entity -> !ZDLFindUtils.isSkipped(entity)).toList();
    }

    private void warnListenersNotGenerated(Map<String, Object> apiModel) {
        List<Map<String, Object>> methods = JSONPath.get(apiModel, "$.services[*].methods[*]", List.of());
        var listenerMethods = methods.stream()
                .filter(method -> !ZDLListenerUtils.rawListenerOccurrences(method).isEmpty())
                .map(method -> method.get("serviceName") + "." + method.get("name"))
                .toList();
        if (!listenerMethods.isEmpty()) {
            log.warn("The ZDL has @listener methods but their listeners are not generated: {}. "
                    + "Set 'implementEventListeners' to true to generate them.", String.join(", ", listenerMethods));
        }
    }

    protected List<Map<String, Object>> getEntitiesByService(Map<String, Object> service, Map<String, Object> apiModel) {
        List entityNames = ((List) service.get("entityNames"));
        if (entityNames.size() == 1 && "*".equals(entityNames.get(0))) {
            entityNames = JSONPath.get(apiModel, "$.entities[*].name");
        }
        entityNames = entityNames.stream().map(entity -> JSONPath.get(apiModel, "$.aggregates." + entity + ".aggregateRoot", entity)).toList();
        List<Map<String, Object>> entitiesByService = (List<Map<String, Object>>) entityNames.stream().map(e -> JSONPath.get(apiModel, "$.entities." + e)).toList();
        List excludedNames = ((List) service.get("excludedNames"));
        if (excludedNames != null && excludedNames.size() > 0) {
            entitiesByService = entitiesByService.stream().filter(e -> !excludedNames.contains(e.get("name"))).collect(Collectors.toList());
        }
        service.put("entityNames", entityNames);
        return entitiesByService;
    }

    protected List<TemplateOutput> generateTemplateOutput(Map<String, Object> contextModel, TemplateInput template, Map<String, Object> extModel) {
        Map<String, Object> model = new HashMap<>();
        // before the configuration map so an explicit option named "generator" keeps its existing meaning
        model.put("generator", new GeneratorMapView(this));
        model.putAll(asConfigurationMap());
        model.put("context", contextModel);
        model.put(sourceProperty, getZDLModel(contextModel));
        model.putAll(extModel);
        model.putAll(templates.getDocumentedOptions());
        return getTemplateEngine().processTemplateNames(model, List.of(template));
    }
}
