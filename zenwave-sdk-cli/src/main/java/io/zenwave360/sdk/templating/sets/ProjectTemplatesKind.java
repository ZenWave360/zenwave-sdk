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
    public void addOption(ProjectTemplates templates, String name, Object value) {
        templates.addDocumentedOption(name, value);
    }

    @Override
    public void attach(ProjectTemplates templates, TemplateSet set) {
        templates.addTemplateHelpers(null, set);
    }
}
