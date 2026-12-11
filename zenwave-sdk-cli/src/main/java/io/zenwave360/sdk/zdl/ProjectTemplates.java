package io.zenwave360.sdk.zdl;

import io.zenwave360.sdk.doc.DocumentedOption;
import io.zenwave360.sdk.generators.Generator;
import io.zenwave360.sdk.templating.OutputFormatType;
import io.zenwave360.sdk.templating.TemplateInput;
import io.zenwave360.sdk.zdl.layouts.ProjectLayout;
import io.zenwave360.sdk.zdl.utils.ZDLAnnotator;
import org.apache.commons.lang3.reflect.FieldUtils;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static java.lang.reflect.Modifier.isPublic;
import static java.lang.reflect.Modifier.isStatic;

/**
 * This file will hold all the project templates for a ZDL project generator.
 *
 * <p>
 * Each variable holds the templates for a specific section of the ZDL model.
 * For instance:
 * </p>
 * <ul>
 *   <li>'entityTemplates' holds the templates to be applied for each entity in the ZDL model</li>
 *   <li>'allEntitiesTemplates' holds the templates to be applied **once** passing all entities as context for the template engine</li>
 *   <li>'singleTemplates' holds the templates to be applied **once** for the entire ZDL model</li>
 * </ul>
 */
public class ProjectTemplates {

    protected String templatesFolder;
    protected ProjectLayout layout;

    public String getTemplatesFolder() {
        return templatesFolder;
    }

    public ProjectLayout getLayout() {
        return layout;
    }

    public void setTemplatesFolder(String templatesFolder) {
        this.templatesFolder = templatesFolder;
    }

    public void setLayout(ProjectLayout layout) {
        this.layout = layout;
    }

    public Map<String, Object> getDocumentedOptions() {
        var options = new LinkedHashMap<String, Object>();
        for (Field field : FieldUtils.getAllFields(getClass())) {
            DocumentedOption documentedOption = field.getAnnotation(DocumentedOption.class);
            if (documentedOption != null) {
                try {
                    options.put(field.getName(), FieldUtils.readField(field, this, true));
                } catch (IllegalAccessException e) {
                    throw new RuntimeException(e);
                }
            }
        }
        options.putAll(additionalDocumentedOptions);
        return options;
    }

    /** Options without a Java field (e.g. declared by a template set manifest), merged into {@link #getDocumentedOptions()}. */
    private final Map<String, Object> additionalDocumentedOptions = new LinkedHashMap<>();

    public void addDocumentedOption(String name, Object value) {
        additionalDocumentedOptions.put(name, value);
    }

    /**
     * Helpers keyed by generator type. A {@code null} key means generic helpers available to every
     * generator that uses this {@code ProjectTemplates} instance.
     */
    private final Map<Class<? extends Generator>, List<Object>> templateHelpers = new LinkedHashMap<>();

    /**
     * Registers a helper for {@code generatorType} and its subclasses.
     * Pass {@code null} for generic helpers shared by every generator using these templates.
     */
    public void addTemplateHelpers(Class<? extends Generator> generatorType, Object helper) {
        templateHelpers.computeIfAbsent(generatorType, key -> new ArrayList<>()).add(helper);
    }

    /**
     * Returns helpers registered for {@code generator}'s type (or a superclass) plus generic helpers
     * registered with a {@code null} generator type.
     */
    public List<Object> getTemplateHelpers(Generator generator) {
        var helpers = new ArrayList<Object>();
        for (var entry : templateHelpers.entrySet()) {
            Class<? extends Generator> type = entry.getKey();
            if (type == null || (generator != null && type.isInstance(generator))) {
                helpers.addAll(entry.getValue());
            }
        }
        return helpers;
    }

    public List<ZDLAnnotator> getZDLAnnotators() { return List.of(); }

    public List<TemplateInput> aggregateTemplates = new ArrayList<>();

    public List<TemplateInput> domainEventsTemplates = new ArrayList<>();
    public List<TemplateInput> entityTemplates = new ArrayList<>();

    public List<TemplateInput> enumTemplates = new ArrayList<>();
    public List<TemplateInput> inputTemplates = new ArrayList<>();

    public List<TemplateInput> inputEnumTemplates = new ArrayList<>();
    public List<TemplateInput> eventEnumTemplates = new ArrayList<>();
    public List<TemplateInput> outputTemplates = new ArrayList<>();
    public List<TemplateInput> serviceTemplates = new ArrayList<>();

    /**
     * Applied once per distinct error of the service methods, with {@code error}:
     * {@code {name, output, exceptionName, outputEntity}} (spec:dsl-kotlin/command-outcomes#co-r12).
     */
    public List<TemplateInput> errorTemplates = new ArrayList<>();

    /** Applied once per {@code @listener} group (one group per referenced zdl api, one per service for same-module bindings). */
    public List<TemplateInput> listenersByApiTemplates = new ArrayList<>();

    /** Applied once per {@code @listener} binding (one per consumed event and method), with its {@code listenerGroup}. */
    public List<TemplateInput> listenerTemplates = new ArrayList<>();

    /** Applied once per referenced AsyncAPI after its consumer mappings have been planned. */
    public List<TemplateInput> asyncApiAdapterByApiTemplates = new ArrayList<>();

    /** Applied once per consumed AsyncAPI channel after its operations have been planned. */
    public List<TemplateInput> asyncApiAdapterByChannelTemplates = new ArrayList<>();

    /**
     * Whether listener templates should be evaluated. Generators that expose listener implementation
     * as an option override this independently from their other framework-specific options.
     */
    public boolean shouldGenerateListeners() {
        return true;
    }

    public List<TemplateInput> externalEventsTemplates = new ArrayList<>();
    public List<TemplateInput> producerTemplates = new ArrayList<>();
    public List<TemplateInput> producerByServiceTemplates = new ArrayList<>();
    public List<TemplateInput> producerByOperationTemplates = new ArrayList<>();

    public List<TemplateInput> consumerTemplates = new ArrayList<>();
    public List<TemplateInput> consumerByServiceTemplates = new ArrayList<>();
    public List<TemplateInput> consumerByOperationTemplates = new ArrayList<>();

    public List<TemplateInput> allEntitiesTemplates = new ArrayList<>();
    public List<TemplateInput> allEnumsTemplates = new ArrayList<>();
    public List<TemplateInput> allInputsTemplates = new ArrayList<>();
    public List<TemplateInput> allOutputsTemplates = new ArrayList<>();
    public List<TemplateInput> allServicesTemplates = new ArrayList<>();
    public List<TemplateInput> allDomainEventsTemplates = new ArrayList<>();
    public List<TemplateInput> allExternalEventsTemplates = new ArrayList<>();
    public List<TemplateInput> singleTemplates = new ArrayList<>();

    public void addTemplate(List<TemplateInput> templates, String sourceFolder, String templateLocation, String targetPackage, String targetFile, OutputFormatType mimeType, Function<Map<String, Object>, Boolean> skip, boolean skipOverwrite) {
        addTemplate(templates, sourceFolder, templateLocation, null, targetPackage, targetFile, mimeType, skip, skipOverwrite);
    }

    public void addTemplate(List<TemplateInput> templates, String sourceFolder, String templateLocation, String targetModule, String targetPackage, String targetFile, OutputFormatType mimeType, Function<Map<String, Object>, Boolean> skip, boolean skipOverwrite) {
        var template = new TemplateInput()
                .withTemplateLocation(joinPath(templatesFolder, sourceFolder, templateLocation))
                .withTargetFile(joinPath(targetModule, sourceFolder, targetPackage, targetFile))
                .withMimeType(mimeType)
                .withSkipOverwrite(skipOverwrite)
                .withSkip(skip);
        templates.add(template);
    }

    public void removeTemplate(List<TemplateInput> templates, String templateLocation) {
        templates.removeIf(template -> template.getTemplateLocation().equals(templateLocation));
    }

    protected String joinPath(String... paths) {
        var tokens = new ArrayList<>();
        for (String path : paths) {
            if (path != null) {
                tokens.add(path);
            }
        }
        return String.join("/", tokens.toArray(new String[tokens.size()]));
    }
}
