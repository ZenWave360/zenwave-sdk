package io.zenwave360.sdk.templating.sets;

import java.util.List;
import java.util.function.Supplier;

import io.zenwave360.sdk.generators.AbstractAsyncapiGenerator;

/**
 * {@link AbstractAsyncapiGenerator.Templates} kind (AsyncAPI generators): slots {@code common}, {@code producer},
 * {@code producerByService}, ... {@code consumerByChannel}; {@code extends} simple names tried in {@link #EXTENDS_PACKAGES}
 * (e.g. {@code SpringKafkaTemplates}), constructors taking the generator are supported; empty base
 * {@code new AbstractAsyncapiGenerator.Templates(emptyBaseFolder)}. Set options without a templates/generator field are not
 * stored here: {@code MainGenerator} binds them to the generator, whose pass-through options reach the template model.
 */
public class AsyncapiTemplatesKind implements TemplatesKind<AbstractAsyncapiGenerator.Templates> {

    /** Packages tried for simple {@code extends} class names. */
    public static final List<String> EXTENDS_PACKAGES = List.of("io.zenwave360.sdk.plugins.templates", "io.zenwave360.sdk.plugins");

    private final String emptyBaseFolder;
    private final List<String> extendsPackages;

    /** @param emptyBaseFolder base templates folder of the empty base (e.g. {@code io/zenwave360/sdk/plugins/AsyncAPIGenerator}) */
    public AsyncapiTemplatesKind(String emptyBaseFolder) {
        this(emptyBaseFolder, EXTENDS_PACKAGES);
    }

    public AsyncapiTemplatesKind(String emptyBaseFolder, List<String> extendsPackages) {
        this.emptyBaseFolder = emptyBaseFolder;
        this.extendsPackages = List.copyOf(extendsPackages);
    }

    @Override
    public Class<AbstractAsyncapiGenerator.Templates> baseType() {
        return AbstractAsyncapiGenerator.Templates.class;
    }

    @Override
    public List<String> extendsPackages() {
        return extendsPackages;
    }

    @Override
    public AbstractAsyncapiGenerator.Templates emptyBase(Class<?> pluginClass) {
        return new AbstractAsyncapiGenerator.Templates(emptyBaseFolder);
    }

    @Override
    public AbstractAsyncapiGenerator.Templates instantiate(Class<? extends AbstractAsyncapiGenerator.Templates> type, Supplier<Object> generator)
            throws ReflectiveOperationException {
        return TemplatesKind.newInstance(type, generator);
    }

    @Override
    public boolean supportsForEach() {
        return false;
    }

    @Override
    public String templatesFolder(AbstractAsyncapiGenerator.Templates templates) {
        return templates.templatesFolder;
    }
}
