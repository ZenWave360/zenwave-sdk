package io.zenwave360.sdk.plugins.templates;

import io.zenwave360.sdk.generators.AbstractAsyncapiGenerator;
import io.zenwave360.sdk.templating.sets.AsyncapiTemplateSetTest;

/**
 * Test base for {@code AbstractAsyncapiGenerator.Templates} sets, in a package tried for simple {@code extends} names.
 * Like {@code SpringKafkaTemplates}, its constructor takes the generator and reads its (already bound) options.
 */
public class SampleAsyncapiTemplates extends AbstractAsyncapiGenerator.Templates {

    /** Bound from the set option of the same name. */
    public String producerSuffix = "Java";

    public SampleAsyncapiTemplates(AsyncapiTemplateSetTest.AsyncapiSetTestGenerator generator) {
        super(AsyncapiTemplateSetTest.BASE_FOLDER);
        addTemplate(producerByServiceTemplates, "producer/Producer.java", "src/main/java/{{serviceName}}Producer.java");
        addTemplate(consumerByChannelTemplates, "consumer/" + generator.style + "/Consumer.java", "src/main/java/{{channelName}}Consumer.java");
        addTemplate(commonTemplates, "common/Removed.md", "REMOVED.md");
    }
}
