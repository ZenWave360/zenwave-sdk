package io.zenwave360.sdk.plugins.templates;

import io.zenwave360.sdk.plugins.AsyncAPIGenerator;

/** Test fixture: templates selected by class name ({@code templates} option); SpringKafka without consumers. */
public class ClassNameTestTemplates extends SpringKafkaTemplates {

    public ClassNameTestTemplates(AsyncAPIGenerator generator) {
        super(generator);
        consumerByChannelTemplates.clear();
    }
}
