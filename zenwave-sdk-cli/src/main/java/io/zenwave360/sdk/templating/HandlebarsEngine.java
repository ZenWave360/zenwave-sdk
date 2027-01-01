package io.zenwave360.sdk.templating;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.github.jknack.handlebars.Context;
import com.github.jknack.handlebars.Handlebars;
import com.github.jknack.handlebars.HandlebarsException;
import com.github.jknack.handlebars.context.FieldValueResolver;
import com.github.jknack.handlebars.context.JavaBeanValueResolver;
import com.github.jknack.handlebars.context.MapValueResolver;
import com.github.jknack.handlebars.helper.ConditionalHelpers;
import com.github.jknack.handlebars.helper.StringHelpers;
import com.github.jknack.handlebars.io.*;
import io.zenwave360.sdk.templating.sets.TemplateSetException;
import io.zenwave360.sdk.templating.sets.TemplateSetSource;
import io.zenwave360.sdk.utils.ClassLoaderUtils;

public class HandlebarsEngine implements TemplateEngine {

    /** Keeps the value of its second param: handlebars.java evaluates the first one twice. */
    private static final String VALUE_HELPER = "zw.value";

    Context context;
    private Object evaluated;
    private final List<TemplateSetTemplateLoader> templateSetLoaders = new ArrayList<>();
    private final ScriptAwareHandlebars scriptAwareHandlebars = new ScriptAwareHandlebars();
    Handlebars handlebars = scriptAwareHandlebars.with(buildTemplateLoader());

    public HandlebarsEngine() {
        context = Context
                .newBuilder(new HashMap<>())
                .resolver(MapValueResolver.INSTANCE, JavaBeanValueResolver.INSTANCE, new FieldValueResolver() {
                    @Override
                    protected Object invokeMember(FieldWrapper field, Object context) {
                        try {
                            return super.invokeMember(field, context);
                        } catch (Exception e) {
                            return null;
                        }
                    }
                })
                .build();
        handlebars.registerHelpers(CustomHandlebarsHelpers.class);
        handlebars.registerHelpers(AnnotationHelper.class);
        handlebars.registerHelpers(StringHelpers.class);
        handlebars.registerHelpers(new VisitedHelper());
        handlebars.registerHelper(VALUE_HELPER, (ignored, options) -> {
            evaluated = options.param(0, null);
            return "";
        });
    }

    /**
     * Adds a template set: locations are resolved from {@code ./.zenwave/templates}, then this set (by location, then by
     * location relative to {@code baseTemplatesFolder}), then the classpath. Sets added later are tried after earlier ones.
     */
    public void addTemplateSource(TemplateSetSource source, String baseTemplatesFolder) {
        templateSetLoaders.add(new TemplateSetTemplateLoader(source, baseTemplatesFolder));
        handlebars.with(buildTemplateLoader());
    }

    private TemplateLoader buildTemplateLoader() {
        List<TemplateLoader> loaders = new ArrayList<>();
        loaders.add(new FolderTemplateLoader());
        loaders.addAll(templateSetLoaders);
        loaders.add(new ProjectClassPathTemplateLoader());
        return new CompositeTemplateLoader(loaders.toArray(new TemplateLoader[0]));
    }

    /** JS engine of the template set {@code helpers:}: inline {@code {{{{js}}}}} blocks (own scope each) can call its functions. */
    public void setScriptHelpers(ScriptHelperEngine scripts) {
        scriptAwareHandlebars.setScripts(scripts);
    }

    public Handlebars getHandlebars() {
        return handlebars;
    }

    /** Helper object that configures the engine itself instead of being scanned for helper methods. */
    public interface Customizer {
        void customize(HandlebarsEngine engine);
    }

    /** Skip function evaluated with the engine processing the template (e.g. inline handlebars conditions). */
    public interface EngineAwareSkip extends Function<Map<String, Object>, Boolean> {
        Boolean apply(HandlebarsEngine engine, Map<String, Object> model);
    }

    @Override
    public void registerHelpers(Object helper) {
        if (helper instanceof Customizer customizer) {
            customizer.customize(this);
        } else {
            handlebars.registerHelpers(helper);
        }
    }

    private boolean isSkipped(TemplateInput templateInput, Map<String, Object> model) {
        var skip = templateInput.getSkip();
        if (skip == null) {
            return false;
        }
        return Boolean.TRUE.equals(skip instanceof EngineAwareSkip engineAwareSkip ? engineAwareSkip.apply(this, model) : skip.apply(model));
    }

    @Override
    public String processInline(String template, Map<String, Object> model) throws IOException {
        return handlebars.compileInline(template).apply(model);
    }

    /** The value of the {@code forEach} expression, not its text. */
    private Object evaluate(ForEach forEach, Map<String, Object> model) {
        try {
            String param = forEach.asParam(name -> handlebars.helper(name) != null);
            handlebars.compileInline("{{" + VALUE_HELPER + " 0 " + param + "}}").apply(model);
            return evaluated;
        } catch (IOException | HandlebarsException e) {
            var error = new TemplateSetException(forEach.entry() + ".forEach: error evaluating '" + forEach.expression() + "': " + e.getMessage());
            error.initCause(e);
            throw error;
        } finally {
            evaluated = null;
        }
    }

    /** Processes the template once per element, each with the model and the element (spec:flows/template-sets#ts-r2). */
    private List<TemplateOutput> processForEach(Map<String, Object> model, TemplateInput templateInput,
            BiFunction<Map<String, Object>, List<TemplateInput>, List<TemplateOutput>> process) {
        ForEach forEach = templateInput.getForEach();
        TemplateInput template = new TemplateInput(templateInput).withForEach(null);
        List<TemplateOutput> outputs = new ArrayList<>();
        for (Object element : forEach.elements(evaluate(forEach, model))) {
            Map<String, Object> elementModel = new HashMap<>(model);
            elementModel.put(forEach.as(), element);
            outputs.addAll(process.apply(elementModel, List.of(template)));
        }
        outputs.forEach(output -> output.setForEach(forEach));
        ForEach.checkTargets(outputs);
        return outputs;
    }

    @Override
    public TemplateOutput processTemplate(Map<String, Object> model, TemplateInput templateInput) {
        return this.processTemplates(model, List.of(templateInput)).get(0);
    }

    @Override
    public List<TemplateOutput> processTemplates(Map<String, Object> apiModel, List<TemplateInput> templateInputs) {
        var currentModel = new HashMap((Map) context.model());
        var contextModel = (Map) context.model();
        contextModel.putAll(apiModel);
        List<TemplateOutput> templateOutputList = new ArrayList<>();
        templateInputs.forEach(templateInput -> {
            if (templateInput.getForEach() != null) {
                templateOutputList.addAll(processForEach(apiModel, templateInput, this::processTemplates));
            } else if (!isSkipped(templateInput, apiModel)) {
                try {
                    String targetFile = handlebars.compileInline(templateInput.getTargetFile()).apply(context);
                    String templateLocation = handlebars.compileInline(templateInput.getTemplateLocation()).apply(context);
                    if (templateInput.isRaw()) {
                        templateOutputList.add(TemplateOutput.raw(targetFile, readRaw(templateLocation), templateInput.isSkipOverwrite()));
                    } else {
                        String content = handlebars.compile(templateLocation).apply(context);
                        templateOutputList.add(new TemplateOutput(targetFile, content, templateInput.getMimeType(), templateInput.isSkipOverwrite()));
                    }
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }
        });
        contextModel.clear();
        contextModel.putAll(currentModel);
        return templateOutputList;
    }

    @Override
    public List<TemplateOutput> processTemplateNames(Map<String, Object> model, TemplateInput templateInput) {
        return this.processTemplateNames(model, List.of(templateInput));
    }

    @Override
    public List<TemplateOutput> processTemplateNames(Map<String, Object> apiModel, List<TemplateInput> templateInputs) {
        var currentModel = new HashMap((Map) context.model());
        var contextModel = (Map) context.model();
        contextModel.putAll(apiModel);
        List<TemplateOutput> templateOutputList = new ArrayList<>();
        templateInputs.forEach(templateInput -> {
            if (templateInput.getForEach() != null) {
                templateOutputList.addAll(processForEach(apiModel, templateInput, this::processTemplateNames));
            } else if (!isSkipped(templateInput, apiModel)) {
                try {
                    String targetFile = handlebars.compileInline(templateInput.getTargetFile()).apply(context);
                    String templateLocation = handlebars.compileInline(templateInput.getTemplateLocation()).apply(context);
                    //                    String content = handlebars.compile(templateLocation).apply(context);
                    templateOutputList.add(new TemplateOutput(templateInput, targetFile, apiModel, templateInput.getMimeType(), templateInput.isSkipOverwrite()));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }
        });
        contextModel.clear();
        contextModel.putAll(currentModel);
        return templateOutputList;
    }

    /**
     * Bytes of a raw (verbatim) template file at {@code location} (exact path, no {@code .hbs} suffix), looked up like
     * templates: {@code ./.zenwave/templates}, then the template sets, then the classpath.
     */
    public byte[] readRaw(String location) throws IOException {
        String path = location.replace('\\', '/').replaceAll("^/+", "");
        File file = new File(FolderTemplateLoader.ROOT, path);
        if (file.isFile()) {
            return Files.readAllBytes(file.toPath());
        }
        for (TemplateSetTemplateLoader loader : templateSetLoaders) {
            byte[] bytes = loader.bytesAt(path);
            if (bytes != null) {
                return bytes;
            }
        }
        URL url = ClassLoaderUtils.getClassLoader().getResource(path);
        if (url != null) {
            try (InputStream in = url.openStream()) {
                return in.readAllBytes();
            }
        }
        throw new FileNotFoundException("raw template not found: " + location);
    }

    /** Templates from the project class loader (CLI --deps, Maven includeProjectClasspath), SDK ones by parent delegation. */
    private static class ProjectClassPathTemplateLoader extends ClassPathTemplateLoader {
        @Override
        protected URL getResource(final String location) {
            return ClassLoaderUtils.getClassLoader().getResource(location.startsWith("/") ? location.substring(1) : location);
        }
    }

    private static class FolderTemplateLoader extends URLTemplateLoader {
        static final String ROOT = "./.zenwave/templates";
        private File root = new File(ROOT);

        @Override
        protected URL getResource(final String location) throws IOException {
            File file = new File(root, location);
            return file.exists() ? file.toURI().toURL() : null;
        }
    }

    /**
     * Templates from a {@link TemplateSetSource}: set root {@code /L}, then {@code /(L relative to baseTemplatesFolder)}.
     * Source filename is the resolved location (like other loaders) so the {@code partial} helper keeps working.
     */
    private static class TemplateSetTemplateLoader extends AbstractTemplateLoader {
        private final TemplateSetSource source;
        private final String basePrefix;

        TemplateSetTemplateLoader(TemplateSetSource source, String baseTemplatesFolder) {
            this.source = source;
            String base = baseTemplatesFolder == null ? "" : TemplateSetSource.normalize(baseTemplatesFolder.replace('\\', '/').replaceAll("^/+", ""));
            this.basePrefix = base == null || base.isEmpty() ? null : base + "/";
        }

        @Override
        public TemplateSource sourceAt(final String uri) throws IOException {
            String location = resolve(normalize(uri));
            String found = find(location.startsWith("/") ? location.substring(1) : location);
            String suffix = getSuffix();
            if (found == null && suffix != null && !suffix.isEmpty() && location.endsWith(suffix + suffix)) {
                // {{> templates/partials/x.hbs}}: set path with suffix, as manifest entry 'template:' paths
                location = location.substring(0, location.length() - suffix.length());
                found = find(location.startsWith("/") ? location.substring(1) : location);
            }
            if (found == null) {
                throw new FileNotFoundException(location);
            }
            return new StringTemplateSource(location, source.readString(found));
        }

        /** Raw file bytes at the set-relative {@code path} (same lookup as templates), null if not in this set. */
        byte[] bytesAt(String path) throws IOException {
            String found = find(path);
            if (found == null) {
                return null;
            }
            try (InputStream in = source.open(found)) {
                return in.readAllBytes();
            }
        }

        /** Set path serving {@code path}: itself, or relative to the base templates folder (implicit override); null if none. */
        private String find(String path) {
            boolean inherited = basePrefix != null && path.startsWith(basePrefix);
            if (!inherited || source.supportsImplicitOverride() || source.isFetched(path)) {
                if (source.exists(path)) {
                    return path;
                }
                if (inherited && source.supportsImplicitOverride()) {
                    String relative = path.substring(basePrefix.length());
                    if (source.exists(relative)) {
                        return relative;
                    }
                }
            }
            return null;
        }
    }
}
