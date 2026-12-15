package io.zenwave360.sdk.plugins;

import io.zenwave360.sdk.templating.TemplateInput;

import java.util.List;

/**
 * Controller templates that render the handler from each service method error exception to its HTTP status
 * (spec:dsl-kotlin/command-outcomes#co-r15), once, with {@code errors}, when the operations have ZDL errors.
 */
public interface ErrorsHandlerTemplates {
    List<TemplateInput> getErrorsHandlerTemplates();
}
