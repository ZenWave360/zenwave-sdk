package io.zenwave360.sdk.zdl;

import java.util.ArrayList;
import java.util.List;

import io.zenwave360.sdk.templating.TemplateInput;

/**
 * Empty, language-neutral base of {@code ZdlProjectPlugin} template sets: no entries, no templates folder and no
 * {@code skip*} functions. Template sets contribute every entry; they choose what is generated.
 *
 * <p>Reuses the {@link ProjectTemplates} slots and declares the OpenAPI slots, rendered only by {@code ZdlProjectPlugin}
 * (by the OpenAPI adapters generator, never by other plugins).
 */
public class ZdlProjectTemplates extends ProjectTemplates {

    /** Slots rendered only by {@code ZdlProjectPlugin}. */
    public static final List<String> OPENAPI_SLOTS = List.of("openApiByApi", "openApiByService", "openApiByOperation", "openApiBySchema");

    /** Applied once per referenced OpenAPI document. */
    public List<TemplateInput> openApiByApiTemplates = new ArrayList<>();

    /** Applied once per ZDL service (operations grouped by matched service). */
    public List<TemplateInput> openApiByServiceTemplates = new ArrayList<>();

    /** Applied once per OpenAPI operation. */
    public List<TemplateInput> openApiByOperationTemplates = new ArrayList<>();

    /** Applied once per OpenAPI {@code components.schemas} entry. */
    public List<TemplateInput> openApiBySchemaTemplates = new ArrayList<>();

    public ZdlProjectTemplates() {
        templatesFolder = null;
    }
}
