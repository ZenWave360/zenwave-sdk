package io.zenwave360.sdk.plugins;

import io.zenwave360.sdk.doc.DocumentedOption;
import io.zenwave360.sdk.zdl.ProjectTemplates;
import io.zenwave360.sdk.zdl.layouts.ProjectLayout;

import io.zenwave360.sdk.templating.TemplateInput;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static io.zenwave360.sdk.templating.OutputFormatType.JAVA;

public class OpenAPIControllersTemplates extends ProjectTemplates implements ErrorsHandlerTemplates {

    @DocumentedOption(description = "Include Controller Unit tests (using ServicesInMemoryConfig)")
    public boolean includeControllerTests = true;

    public Function<Map<String, Object>, Boolean> skipControllerTests = (model) -> !includeControllerTests;

    /** Rendered once with {@code errors}, when the operations have ZDL errors (spec:dsl-kotlin/command-outcomes#co-r15). */
    public List<TemplateInput> errorsHandlerTemplates = new ArrayList<>();

    @Override
    public List<TemplateInput> getErrorsHandlerTemplates() {
        return errorsHandlerTemplates;
    }

    public OpenAPIControllersTemplates() {
        setTemplatesFolder("io/zenwave360/sdk/plugins/OpenAPIControllersGenerator");

        var layoutNames = new ProjectLayout(); // layoutNames
        this.addTemplate(this.singleTemplates, "src/main/java", "web/mappers/BaseMapper.java",
                layoutNames.adaptersWebMappersCommonPackage, "BaseMapper.java", JAVA, null, false);
        this.addTemplate(this.serviceTemplates, "src/main/java", "web/mappers/ServiceDTOsMapper.java",
                layoutNames.adaptersWebMappersPackage, "{{serviceName}}DTOsMapper.java", JAVA, null, true);
        this.addTemplate(this.serviceTemplates, "src/main/java", "web/{{webFlavor}}/ServiceApiController.java",
                layoutNames.adaptersWebPackage, "{{serviceName}}ApiController.java", JAVA, null, false);
        this.addTemplate(this.serviceTemplates, "src/test/java", "web/{{webFlavor}}/ServiceApiControllerTest.java",
                layoutNames.adaptersWebPackage, "{{serviceName}}ApiControllerTest.java", JAVA, skipControllerTests, true);
        this.addTemplate(this.errorsHandlerTemplates, "src/main/java", "web/ErrorsExceptionHandler.java",
                layoutNames.adaptersWebPackage, "ErrorsExceptionHandler.java", JAVA, null, false);
    }
}
