package io.zenwave360.sdk;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.zenwave360.sdk.generators.Generator;
import io.zenwave360.sdk.parsers.Parser;
import io.zenwave360.sdk.parsers.WithProjectClassLoader;
import io.zenwave360.sdk.plugins.ConfigurationProvider;
import io.zenwave360.sdk.processors.GeneratedFilesProcessor;
import io.zenwave360.sdk.processors.Processor;
import io.zenwave360.sdk.templating.ForEach;
import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.templating.sets.TemplateSet;
import io.zenwave360.sdk.templating.sets.TemplateSetException;
import io.zenwave360.sdk.templating.sets.TemplateSetFormatters;
import io.zenwave360.sdk.templating.sets.TemplateSetLoader;
import io.zenwave360.sdk.templating.sets.TemplateSetAware;
import io.zenwave360.sdk.templating.sets.TemplateSetReference;
import io.zenwave360.sdk.templating.sets.TemplatesKind;
import io.zenwave360.sdk.utils.ClassLoaderUtils;
import io.zenwave360.sdk.utils.CommaSeparatedCollectionDeserializationHandler;
import io.zenwave360.sdk.utils.ObjectInstantiatorDeserializationHandler;
import io.zenwave360.sdk.writers.TemplateWriter;
import io.zenwave360.sdk.zdl.GeneratedProjectFiles;
import io.zenwave360.sdk.zdl.ProjectTemplates;
import org.apache.commons.lang3.reflect.FieldUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public class MainGenerator {

    private Logger log = LoggerFactory.getLogger(getClass());

    public void generate(Plugin configuration) throws Exception {
        log.debug("Executing 'generate' with config Options {}", configuration.getOptions());
        // before processOptions(): plugins may add defaults (e.g. formatter) that are not user choices
        Map<String, Object> userOptionsSnapshot = new LinkedHashMap<>();
        configuration.getOptions().forEach((k, v) -> userOptionsSnapshot.put(k, copy(v)));
        log.debug("Processed Options {}", configuration.processOptions());
        List<Class> chain = configuration.getChain();
        if (chain == null || chain.isEmpty()) {
            throw new IllegalArgumentException("Plugin '" + configuration.getClass().getName() + "' does not define a processor chain.");
        }
        log.debug("Processors chain is {}", chain.stream().map(c -> c.getName()).collect(Collectors.toList()));
        Map<String, Object> model = new HashMap<>();
        GeneratedProjectFiles generatedProjectFiles = new GeneratedProjectFiles();

        ClassLoaderUtils.withProjectClassLoader(configuration.getProjectClassLoader(), () -> {
            runChain(chain, configuration, model, generatedProjectFiles, userOptionsSnapshot);
            return null;
        });
    }

    private void runChain(List<Class> chain, Plugin configuration, Map<String, Object> model,
            GeneratedProjectFiles generatedProjectFiles, Map<String, Object> userOptions) throws Exception {
        int chainIndex = 0;
        List<TemplateSet> templateSets = new ArrayList<>();
        try {
            for (Class pluginClass : chain) {
                log.debug("Executing chained pluginClass {}", pluginClass);
                Object plugin = pluginClass.getDeclaredConstructor().newInstance();
                TemplateSet templateSet = configure(chainIndex, plugin, configuration);
                if (templateSet != null) {
                    templateSets.add(templateSet);
                }
                TemplateSetFormatters.apply(plugin, templateSets, isUserOption(userOptions, plugin, chainIndex, "formatter"));
                chainIndex++;
                model = runPlugin(plugin, configuration, model, generatedProjectFiles);
            }
        } finally {
            templateSets.forEach(templateSet -> templateSet.getSource().close()); // e.g. zip files
        }
    }

    /** True if the option was set by the user in any layer: top level, plugin simple/full class name, or chain index. */
    private static boolean isUserOption(Map<String, Object> userOptions, Object plugin, int chainIndex, String name) {
        if (userOptions.containsKey(name)) {
            return true;
        }
        for (String layer : new String[] {plugin.getClass().getSimpleName(), plugin.getClass().getName(), String.valueOf(chainIndex),
                plugin.getClass().getSuperclass().getSimpleName(), plugin.getClass().getSuperclass().getName()}) {
            if (userOptions.get(layer) instanceof Map<?, ?> map && map.containsKey(name)) {
                return true;
            }
        }
        return false;
    }

    private Map<String, Object> runPlugin(Object plugin, Plugin configuration, Map<String, Object> model,
            GeneratedProjectFiles generatedProjectFiles) throws Exception {
        // deprecated: only for third-party implementations that still read it; SDK code reads ClassLoaderUtils
        if (plugin instanceof WithProjectClassLoader) {
            ((WithProjectClassLoader) plugin).withProjectClassLoader(configuration.getProjectClassLoader());
        }
        if (plugin instanceof Parser) {
            model.putAll(((Parser) plugin).parse());
        }
        if (plugin instanceof ConfigurationProvider) {
            ((ConfigurationProvider) plugin).updateConfiguration(configuration, model);
        }
        if (plugin instanceof Processor) {
            model = ((Processor) plugin).process(model);
        }
        if (plugin instanceof Generator) {
            generatedProjectFiles.addAll(((Generator) plugin).generate(model));
            ForEach.checkTargets(generatedProjectFiles.getAllTemplateOutputs());
        }
        if (plugin instanceof GeneratedFilesProcessor) {
            ((GeneratedFilesProcessor) plugin).process(generatedProjectFiles);
        }
        if (plugin instanceof TemplateWriter) {
            ((TemplateWriter) plugin).write(generatedProjectFiles.getAllTemplateOutputs());
        }
        return model;
    }

    /**
     * Binds options to the plugin. If its {@code templates} option denotes a template set, the set is loaded into the
     * plugin's {@code templates} (or handed to a {@link TemplateSetAware} plugin) and returned; its source stays open while
     * they are rendered: the caller owns it and closes it with {@code set.getSource().close()} (also reachable with
     * {@code TemplateSet.of(templates)} for {@code ProjectTemplates}; matters for .zip sets). On failure nothing is left open.
     * For {@link TemplateSetAware} plugins use {@link #applyTemplateSetConfiguration}, which returns the set to close.
     */
    public static void applyConfiguration(int chainIndex, Object plugin, Plugin configuration) throws Exception {
        configure(chainIndex, plugin, configuration);
    }

    /** As {@link #applyConfiguration}, returning the loaded template set (the caller closes its source), null if none. */
    public static TemplateSet applyTemplateSetConfiguration(int chainIndex, Object plugin, Plugin configuration) throws Exception {
        return configure(chainIndex, plugin, configuration);
    }

    /**
     * Binds options to the plugin. A {@code templates} option denoting a template set (see {@link TemplateSetReference})
     * is loaded for this plugin and returned (caller closes its source), else null. If binding fails the source is closed.
     */
    private static TemplateSet configure(int chainIndex, Object plugin, Plugin configuration) throws Exception {
        Map<String, Object> options = configuration.getOptions();
        Object processorFullClassOptions = options.get(plugin.getClass().getName());
        Object processorSimpleClassOptions = options.get(plugin.getClass().getSimpleName());
        Object chainIndexOptions = options.get(String.valueOf(chainIndex));

        var templatesField = FieldUtils.getField(plugin.getClass(), "templates");
        if (plugin instanceof TemplateSetAware<?> aware) {
            Map<String, Object> userOptions = userOptions(options, processorSimpleClassOptions, processorFullClassOptions, chainIndexOptions);
            var reference = userOptions.get("templates") instanceof String value && !aware.isBuiltInTemplates(value) ? TemplateSetReference.parse(value, null).orElse(null) : null;
            if (reference != null) {
                return configureTemplateSet(aware, reference, plugin, configuration, userOptions, options, processorSimpleClassOptions,
                        processorFullClassOptions, chainIndexOptions, templatesField);
            }
        }
        TemplateSet templateSet = null;
        ProjectTemplates templateSetTemplates = null;
        if (templatesField != null && ProjectTemplates.class.isAssignableFrom(templatesField.getType())) {
            Map<String, Object> userOptions = userOptions(options, processorSimpleClassOptions, processorFullClassOptions, chainIndexOptions);
            Object templatesValue = userOptions.get("templates");
            var reference = templatesValue instanceof String value ? TemplateSetReference.parse(value, null).orElse(null) : null;
            if (reference != null) {
                templateSet = loadTemplateSet(reference, configuration, plugin, userOptions);
                templateSetTemplates = templateSet.getTemplates();
                if (!templatesField.getType().isInstance(templateSetTemplates)) {
                    templateSet.getSource().close();
                    throw new TemplateSetException("templates '" + templatesValue + "': " + templateSetTemplates.getClass().getName()
                            + " is not a " + templatesField.getType().getName() + " (required by " + plugin.getClass().getName() + ")");
                }
                // bind without the set location (the instance is written below). Declared options bind their resolved value
                // (the user value coerced to the declared type, else the default) in every layer that sets them
                Map<String, Object> resolved = templateSet.getOptionValues();
                options = withoutTemplates(options);
                options.putAll(resolved);
                processorSimpleClassOptions = withResolved(withoutTemplates(processorSimpleClassOptions), resolved);
                processorFullClassOptions = withResolved(withoutTemplates(processorFullClassOptions), resolved);
                chainIndexOptions = withResolved(withoutTemplates(chainIndexOptions), resolved);
            }
        }

        try {
            bind(plugin, configuration, options, processorSimpleClassOptions, processorFullClassOptions, chainIndexOptions, templatesField, templateSetTemplates);
        } catch (Exception | Error e) {
            if (templateSet != null) {
                templateSet.getSource().close(); // not returned: the caller cannot close it
            }
            throw e;
        }
        return templateSet;
    }

    private static void bind(Object plugin, Plugin configuration, Map<String, Object> options, Object processorSimpleClassOptions,
            Object processorFullClassOptions, Object chainIndexOptions, java.lang.reflect.Field templatesField, ProjectTemplates templateSetTemplates)
            throws Exception {
        // layout placeholders see the options being bound: with a template set, its option defaults too
        // (e.g. {{persistence}} = set default when neither user nor ZDL config sets it); same map as getProcessedLayout() otherwise
        var layout = configuration.layout != null ? configuration.layout.processedLayout(options) : null;
        mapper.updateValue(plugin, options);
        if (processorSimpleClassOptions != null) {
            mapper.updateValue(plugin, processorSimpleClassOptions);
        }
        if (processorFullClassOptions != null) {
            mapper.updateValue(plugin, processorFullClassOptions);
        }
        if (chainIndexOptions != null) {
            mapper.updateValue(plugin, chainIndexOptions);
        }
        if (layout != null && FieldUtils.getField(plugin.getClass(), "layout") != null) {
            FieldUtils.writeField(plugin, "layout", layout);
        }
        if (templateSetTemplates != null) {
            templatesField.set(plugin, templateSetTemplates);
        }

        if (templatesField != null) {
            var templates = templatesField.get(plugin);
            if(templates instanceof ProjectTemplates projectTemplates) {
                mapper.updateValue(templates, options);
                projectTemplates.setLayout(layout);
            }
        }

        if (plugin instanceof Generator generator) {
            generator.configuration = configuration;
        }

        try {
            plugin.getClass().getMethod("onPropertiesSet").invoke(plugin);
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            // ignore
        }

        if (templatesField != null && plugin instanceof Generator generator) {
            var templates = templatesField.get(plugin);
            if (templates instanceof ProjectTemplates projectTemplates) {
                // customizers (template sets) last: their base skip* helpers must win over same-named plugin helpers
                projectTemplates.getTemplateHelpers(generator).stream()
                        .sorted(java.util.Comparator.comparing(helper -> helper instanceof io.zenwave360.sdk.templating.HandlebarsEngine.Customizer))
                        .forEach(helper -> generator.getTemplateEngine().registerHelpers(helper));
            }
        }
    }

    /** Options of every layer merged (later layers win); the {@code templates} value is the last layer's that sets it. */
    private static Map<String, Object> userOptions(Object... layers) {
        Map<String, Object> userOptions = new LinkedHashMap<>();
        for (Object layer : layers) {
            if (layer instanceof Map<?, ?> map) {
                map.forEach((k, v) -> userOptions.put(String.valueOf(k), v));
            }
        }
        return userOptions;
    }

    /**
     * {@link TemplateSetAware} plugin with a template set reference: the set is loaded as the plugin's templates kind; before
     * its base is instantiated the options (the set's resolved values replacing user values of declared options, plus the
     * set defaults; {@code templates} kept as given) are bound to the plugin, so a base constructed with the plugin sees them.
     * Then the set is registered on the plugin's engine and handed over with {@link TemplateSetAware#useTemplateSet}.
     */
    private static <T> TemplateSet configureTemplateSet(TemplateSetAware<T> aware, TemplateSetReference reference, Object plugin, Plugin configuration,
            Map<String, Object> userOptions, Map<String, Object> options, Object processorSimpleClassOptions, Object processorFullClassOptions,
            Object chainIndexOptions, java.lang.reflect.Field templatesField) throws Exception {
        TemplatesKind<T> kind = aware.templatesKind();
        var source = reference.openSource(configuration.authentication, userOptions);
        TemplateSet templateSet;
        try {
            templateSet = TemplateSetLoader.forSource(source)
                    .authentication(configuration.authentication)
                    .section(reference.section())
                    .plugin(configuration.getClass())
                    .kind(kind)
                    .generatorInstance(plugin)
                    .options(userOptions)
                    .sdkVersion(TemplateSetLoader.runningSdkVersion())
                    .beforeBase(resolved -> {
                        Map<String, Object> top = copy(options);
                        top.putAll(resolved);
                        try {
                            bind(plugin, configuration, top, withResolved(copy(processorSimpleClassOptions), resolved),
                                    withResolved(copy(processorFullClassOptions), resolved), withResolved(copy(chainIndexOptions), resolved), templatesField, null);
                        } catch (RuntimeException e) {
                            throw e;
                        } catch (Exception e) {
                            throw new BindException(e);
                        }
                    })
                    .load();
        } catch (BindException e) {
            source.close();
            throw e.getCause();
        } catch (RuntimeException | Error e) {
            source.close();
            throw e;
        }
        try {
            aware.useTemplateSet(templateSet, kind.baseType().cast(templateSet.getTemplatesInstance()));
            if (plugin instanceof Generator generator) {
                // last: the set skip* helpers win over same-named helpers registered by the plugin or its base
                generator.getTemplateEngine().registerHelpers(templateSet);
            }
        } catch (RuntimeException | Error e) {
            templateSet.getSource().close();
            throw e;
        }
        return templateSet;
    }

    /** Checked binding failure carried through the loader callback. */
    private static final class BindException extends RuntimeException {
        BindException(Exception cause) {
            super(cause);
        }

        @Override
        public synchronized Exception getCause() {
            return (Exception) super.getCause();
        }
    }

    /** Replaces, in an options map copy, the declared option values it sets with their resolved values; non-maps as is. */
    private static <T> T withResolved(T options, Map<String, Object> resolved) {
        if (options instanceof Map<?, ?> map) {
            Map<String, Object> layer = (Map<String, Object>) map;
            resolved.forEach((name, value) -> layer.computeIfPresent(name, (k, v) -> value));
        }
        return options;
    }

    private static TemplateSet loadTemplateSet(TemplateSetReference reference, Plugin configuration, Object plugin, Map<String, Object> userOptions) {
        var source = reference.openSource(configuration.authentication, userOptions);
        try {
            return TemplateSetLoader.forSource(source)
                    .authentication(configuration.authentication)
                    .section(reference.section())
                    .plugin(configuration.getClass())
                    .generator(plugin.getClass())
                    .options(userOptions)
                    .sdkVersion(TemplateSetLoader.runningSdkVersion())
                    .load();
        } catch (RuntimeException e) {
            source.close();
            throw e;
        }
    }

    /** Copy of an options map without the {@code templates} key; non-maps are returned as is. */
    private static <T> T withoutTemplates(T options) {
        T copy = copy(options);
        if (copy instanceof Map<?, ?> map) {
            map.remove("templates");
        }
        return copy;
    }

    /** Copy of an options map (String keys); non-maps are returned as is. */
    private static <T> T copy(T options) {
        if (options instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((k, v) -> copy.put(String.valueOf(k), v));
            return (T) copy;
        }
        return options;
    }

    private static final ObjectMapper mapper = new ObjectMapper();
    static {
        mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        mapper.enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY);
        mapper.addHandler(new ObjectInstantiatorDeserializationHandler());
        mapper.addHandler(new CommaSeparatedCollectionDeserializationHandler());
    }

}
