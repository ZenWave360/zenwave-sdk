package io.zenwave360.sdk.templating.sets;

import java.lang.reflect.Field;
import java.util.List;

import io.zenwave360.sdk.plugins.ZdlProjectPlugin;
import io.zenwave360.sdk.zdl.ProjectTemplates;
import io.zenwave360.sdk.zdl.ZdlProjectTemplates;

/**
 * {@link ProjectTemplates} kind: {@code extends} in {@code io.zenwave360.sdk.plugins} / {@code io.zenwave360.sdk.zdl}, empty
 * base {@link ZdlProjectTemplates} for {@link ZdlProjectPlugin} else {@link ProjectTemplates}; slots without
 * {@link TemplateSetLoader#NOT_RENDERED_SLOTS} (declared by {@code ProjectTemplates}) and, except for {@code ZdlProjectPlugin},
 * {@link ZdlProjectTemplates#OPENAPI_SLOTS}; undeclared-field options are documented options; the set is a generic helper.
 */
final class ProjectTemplatesKind implements TemplatesKind<ProjectTemplates> {

    @Override
    public Class<ProjectTemplates> baseType() {
        return ProjectTemplates.class;
    }

    @Override
    public List<String> extendsPackages() {
        return TemplateSetLoader.EXTENDS_PACKAGES;
    }

    @Override
    public ProjectTemplates emptyBase(Class<?> pluginClass) {
        return pluginClass == ZdlProjectPlugin.class ? new ZdlProjectTemplates() : new ProjectTemplates();
    }

    @Override
    public ProjectTemplates fallbackBase(Class<?> pluginClass) {
        return new ProjectTemplates();
    }

    @Override
    public String templatesFolder(ProjectTemplates templates) {
        return templates.getTemplatesFolder();
    }

    @Override
    public boolean isSlot(Field field, Class<?> pluginClass) {
        String slot = field.getName().substring(0, field.getName().length() - SLOT_SUFFIX.length());
        if (field.getDeclaringClass() == ProjectTemplates.class && TemplateSetLoader.NOT_RENDERED_SLOTS.contains(slot)) {
            return false;
        }
        // rendered only by ZdlProjectPlugin
        return pluginClass == null || pluginClass == ZdlProjectPlugin.class || !ZdlProjectTemplates.OPENAPI_SLOTS.contains(slot);
    }

    @Override
    public String unknownSlotProblem(String slot, Class<?> pluginClass) {
        return TemplateSetLoader.NOT_RENDERED_SLOTS.contains(slot) ? "slot '" + slot + "' is not rendered by ProjectTemplates generators"
                : ZdlProjectTemplates.OPENAPI_SLOTS.contains(slot) && pluginClass != null && pluginClass != ZdlProjectPlugin.class
                        ? "slot '" + slot + "' is not rendered by " + TemplateSetLoader.pluginId(pluginClass)
                        : "unknown slot '" + slot + "'";
    }

    @Override
    public List<String> slotKeys(String slot) {
        return switch (slot) {
            case "aggregate", "error" -> List.of(slot);
            case "entity", "input", "output" -> List.of("entity");
            case "enum", "inputEnum", "eventEnum" -> List.of("enum", "aggregates");
            case "service" -> List.of("service", "entities");
            case "domainEvents" -> List.of("event");
            case "listenersByApi" -> List.of("listenerGroup", "apiId");
            case "listener" -> List.of("listener", "listenerGroup", "apiId");
            case "allEntities" -> List.of("entities");
            case "allEnums" -> List.of("enums");
            case "allInputs" -> List.of("inputs");
            case "allOutputs" -> List.of("outputs");
            case "allServices" -> List.of("services", "entities");
            case "allDomainEvents", "allExternalEvents" -> List.of("events");
            case "asyncApiAdapterByApi" -> List.of("asyncapi", "apiId", "apiName", "asyncapiAdaptersModulePrefix", "generatedMappings");
            case "asyncApiAdapterByChannel" -> List.of("asyncapi", "apiId", "apiName", "asyncapiAdaptersModulePrefix", "channelName", "consumerServiceName",
                    "consumerServiceInterfaceName", "consumerServiceInterfaceType", "operations", "serviceDependencies", "hasServiceDependencies",
                    "hasGeneratedMappings", "hasConstructorDependencies");
            case "openApiByApi" -> List.of("api", "openapi", "operations");
            case "openApiByService" -> List.of("api", "openapi", "groupKind", "groupName", "service", "serviceName", "operations");
            case "openApiByOperation" -> List.of("api", "openapi", "operation", "method", "service");
            case "openApiBySchema" -> List.of("api", "openapi", "schemaName", "schema", "zdlType");
            default -> List.of();
        };
    }

    @Override
    public void addOption(ProjectTemplates templates, String name, Object value) {
        templates.addDocumentedOption(name, value);
    }

    @Override
    public void attach(ProjectTemplates templates, TemplateSet set) {
        templates.addTemplateHelpers(null, set);
    }
}
