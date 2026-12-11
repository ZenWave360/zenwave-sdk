package io.zenwave360.sdk.plugins.templates;

import io.zenwave360.sdk.plugins.AsyncAPIGenerator;

/** Test fixture: templates with a {@code flavor} field (also a template set option) observed when templates are evaluated. */
public class FieldTestTemplates extends SpringKafkaTemplates {

    public static volatile String observedFlavor;

    public String flavor = "field-initial";

    public FieldTestTemplates(AsyncAPIGenerator generator) {
        super(generator);
        addTemplate(commonTemplates, "shared/producer/IProducer.java", "unused.txt", io.zenwave360.sdk.templating.OutputFormatType.JAVA, model -> {
            observedFlavor = flavor;
            return true;
        }, false);
    }
}
