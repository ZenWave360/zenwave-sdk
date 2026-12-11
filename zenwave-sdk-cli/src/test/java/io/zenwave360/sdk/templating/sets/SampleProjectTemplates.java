package io.zenwave360.sdk.templating.sets;

import io.zenwave360.sdk.doc.DocumentedOption;
import io.zenwave360.sdk.zdl.ProjectTemplates;

import java.util.Map;
import java.util.function.Function;

import static io.zenwave360.sdk.templating.OutputFormatType.JAVA;
import static io.zenwave360.sdk.templating.OutputFormatType.YAML;

/** Base templates for template set tests (stand-in for plugin ProjectTemplates subclasses). */
public class SampleProjectTemplates extends ProjectTemplates {

    public enum Persistence { mongodb, jpa }

    @DocumentedOption(description = "documented flag")
    public boolean useFoo = false;

    public String style = "imperative";

    public Persistence persistence = Persistence.mongodb;

    protected Function<Map<String, Object>, Boolean> skipEntityRepository = model -> Boolean.TRUE.equals(model.get("skipRepo"));

    protected Function<Map<String, Object>, Boolean> skipJpa = model -> persistence != Persistence.jpa;

    public SampleProjectTemplates() {
        setTemplatesFolder("template-sets/sample-base");
        addTemplate(entityTemplates, "src/main/java", "Entity.java", "pkg", "{{entity.name}}.java", JAVA, null, false);
        addTemplate(entityTemplates, "src/main/java", "EntityRepository.java", "pkg", "{{entity.name}}Repository.java", JAVA, skipEntityRepository, true);
        addTemplate(entityTemplates, "src/main/java", "{{persistence}}/Mapper.java", "pkg", "{{entity.name}}Mapper.java", JAVA, null, true);
        addTemplate(singleTemplates, "src/main/resources", "application.yml", null, "application.yml", YAML, null, false);
    }

    /** Not a template slot catalog entry: wrong element type. */
    public java.util.List<String> notASlotTemplates = new java.util.ArrayList<>();
}
