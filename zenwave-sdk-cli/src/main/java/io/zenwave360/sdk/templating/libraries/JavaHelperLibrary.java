package io.zenwave360.sdk.templating.libraries;

import static io.zenwave360.sdk.templating.libraries.HelperFunction.of;

import java.util.List;
import java.util.Map;

import io.zenwave360.sdk.zdl.utils.ZDLJavaSignatureUtils;

/**
 * {@code java}: Java types and signatures for the ZDL model (curated from {@code ZDLJavaSignatureUtils}), framework neutral
 * (the same strings the SDK Spring templates use). Signature functions need the model as processed by the SDK ZDL
 * generators ({@code javaServiceMethod} entries in service methods).
 */
public class JavaHelperLibrary implements HelperLibrary {

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static final List<HelperFunction> FUNCTIONS = List.of(
            of("javaType", "field", "String", "Java type of a field: `byte[]` for `Blob`/`AnyBlob`/`ImageBlob`, `String` for `TextBlob`, else the ZDL type.",
                    a -> ZDLJavaSignatureUtils.javaType(a.map(0))),
            of("fieldType", "field, prefix?, suffix?", "String",
                    "Declared type of a field: `prefix` + `javaType` + `suffix`; arrays as `List<...>` (byte arrays `byte[]`).",
                    a -> ZDLJavaSignatureUtils.fieldType(a.map(0), a.string(1, ""), a.string(2, ""))),
            of("fieldTypeInitializer", "field", "String", "Initializer of a field declaration: `= <initialValue>`, `= new ArrayList<>()` for arrays, else empty.",
                    a -> ZDLJavaSignatureUtils.fieldTypeInitializer(a.map(0))),
            of("relationshipFieldType", "relationship, prefix?, suffix?", "String", "Declared type of a relationship field (`Set<...>` for collections).",
                    a -> ZDLJavaSignatureUtils.relationshipFieldType(a.map(0), a.string(1, ""), a.string(2, ""))),
            of("relationshipFieldTypeInitializer", "relationship", "String", "Initializer of a relationship field: `= new HashSet<>()` for collections, else empty.",
                    a -> ZDLJavaSignatureUtils.relationshipFieldTypeInitializer(a.map(0))),
            of("populateField", "field", "String", "Sample Java value expression for a field (tests, initializers).",
                    a -> ZDLJavaSignatureUtils.populateField(a.map(0))),
            of("methodParametersSignature", "idJavaType, method, zdl, artifactType?", "String",
                    "Parameters of a service method (`Long id, CustomerInput input`); `id` typed `idJavaType`; parameter annotations scoped to `artifactType` (null: only unscoped ones).",
                    a -> ZDLJavaSignatureUtils.methodParametersSignature(a.string(3), a.string(0), a.map(1), a.map(2))),
            of("methodParametersCallSignature", "method, zdl", "String", "Argument names of a service method call (`id, input`).",
                    a -> ZDLJavaSignatureUtils.methodParametersCallSignature(a.map(0), a.map(1))),
            of("methodParameterType", "method, zdl", "String", "Type of the method input: `java.util.Map` for `@patch`, else the parameter type.",
                    a -> ZDLJavaSignatureUtils.methodParameterType(a.map(0), a.map(1))),
            of("methodMainParameter", "method, zdl", "String", "Main parameter type of a method (inner complex type for `@inline` inputs), or null.",
                    a -> ZDLJavaSignatureUtils.findServiceMethodMainParameter(a.map(0), a.map(1))),
            of("methodReturnType", "method, artifactType?", "String",
                    "Return type of a service method: `void`, `Page<T>` (paginated), `List<T>`, `Optional<T>`, `CompletableFuture<T>` (`@async`) or `T`; with `artifactType`, prefixed by its scoped return annotations.",
                    a -> a.size() > 1 ? ZDLJavaSignatureUtils.methodReturnType(a.string(1), a.map(0)) : ZDLJavaSignatureUtils.methodReturnType(a.map(0))),
            of("mapperInputSignature", "inputType, zdl", "String", "Mapper method parameters for an input type (fields of `@inline` inputs, else `Type input`).",
                    a -> ZDLJavaSignatureUtils.mapperInputSignature(a.string(0), a.map(1))),
            of("mapperInputCallSignature", "inputType, zdl", "String", "Argument names matching `mapperInputSignature`.",
                    a -> ZDLJavaSignatureUtils.mapperInputCallSignature(a.string(0), a.map(1))),
            of("mapperInputAnnotations", "inputType, zdl", "List<Map>", "MapStruct `@Mapping` pairs `[{source, target}]` for `@inline` inputs.",
                    a -> ZDLJavaSignatureUtils.mapperInputAnnotations(a.string(0), a.map(1))),
            of("inputSignature", "inputType, method, zdl", "List<String>", "Parameter declarations for an input type (`Type name` items; `method` may be null).",
                    a -> ZDLJavaSignatureUtils.inputSignature(a.string(0), a.map(1), a.map(2))),
            of("inputFieldInitializer", "inputType, zdl", "String", "`Type name = null;` lines for the input parameters.",
                    a -> ZDLJavaSignatureUtils.inputFieldInitializer(a.string(0), a.map(1))),
            of("methodInputCall", "method, zdl", "List<String>", "Arguments to pass the method input (field names of `@inline` inputs, else `Type input`).",
                    a -> ZDLJavaSignatureUtils.methodInputCall(a.map(0), a.map(1))),
            of("naturalIdsRepoMethodSignature", "entity", "String", "Repository finder by natural ids: `java.util.Optional<Entity> findByAAndB(A a, B b)`.",
                    a -> ZDLJavaSignatureUtils.naturalIdsRepoMethodSignature(a.map(0))),
            of("naturalIdsRepoMethodCallSignature", "entity", "String", "Call of that finder: `findByAAndB(a, b)`.",
                    a -> ZDLJavaSignatureUtils.naturalIdsRepoMethodCallSignature(a.map(0))),
            of("fieldsParamsSignature", "fields", "String", "`Type name, ...` for a list of fields.",
                    a -> ZDLJavaSignatureUtils.fieldsParamsSignature((List<Map>) (List) a.list(0))),
            of("fieldsParamsCallSignature", "fields", "String", "`name, ...` for a list of fields.",
                    a -> ZDLJavaSignatureUtils.fieldsParamsCallSignature((List<Map>) (List) a.list(0))));

    @Override
    public String id() {
        return "java";
    }

    @Override
    public String description() {
        return "Java types and signatures (fields, relationships, service methods, mappers, natural id finders)";
    }

    @Override
    public List<HelperFunction> functions() {
        return FUNCTIONS;
    }
}
