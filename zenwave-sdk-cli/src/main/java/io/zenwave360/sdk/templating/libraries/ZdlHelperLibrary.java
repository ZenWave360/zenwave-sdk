package io.zenwave360.sdk.templating.libraries;

import static io.zenwave360.sdk.templating.libraries.HelperFunction.of;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.zenwave360.sdk.utils.JSONPath;
import io.zenwave360.sdk.zdl.utils.ZDLCommandResultUtils;
import io.zenwave360.sdk.zdl.utils.ZDLFindUtils;
import io.zenwave360.sdk.zdl.utils.ZDLHttpUtils;
import io.zenwave360.sdk.zdl.utils.ZDLListenerUtils;
import io.zenwave360.sdk.zdl.utils.ZDLMethodRoleUtils;
import io.zenwave360.sdk.zdl.utils.ZDLRuleUtils;

/**
 * {@code zdl}: language neutral queries on the ZDL model (curated from {@code ZDLFindUtils}, {@code ZDLHttpUtils},
 * {@code ZDLListenerUtils}) plus {@code jsonPath}. The model ({@code zdl}) is always the last required parameter.
 */
public class ZdlHelperLibrary implements HelperLibrary {

    private static final List<HelperFunction> FUNCTIONS = List.of(
            of("jsonPath", "object, path, default?", "Object",
                    "JSONPath query on any model value; `default` when the result is null (and the object is not null).",
                    a -> a.size() > 2 ? JSONPath.get(a.get(0), a.string(1), a.get(2)) : JSONPath.get(a.get(0), a.string(1))),
            of("naturalIdFields", "entity", "List<Map>", "Fields of the entity marked `@naturalId`.",
                    a -> ZDLFindUtils.naturalIdFields(a.map(0))),
            of("methodEntity", "method, zdl", "Map", "Entity returned by the method when its service has a single aggregate and the method returns it; else null.",
                    a -> ZDLFindUtils.methodEntity(a.map(0), a.map(1))),
            of("methodEvents", "method", "List<String>", "Event names of the method `withEvents`, flattened (alternatives `[A B]` included).",
                    a -> ZDLFindUtils.methodEventsFlatList(a.map(0))),
            of("methodsWithEvents", "zdl", "List<Map>", "Service methods that declare `withEvents`.",
                    a -> ZDLFindUtils.methodsWithEvents(a.map(0))),
            of("aggregateEvents", "aggregate", "List<String>", "Event names of all commands of an aggregate (no duplicates).",
                    a -> ZDLFindUtils.aggregateEvents(a.map(0))),
            of("findAggregateCommandsForMethod", "method, zdl", "List<Map>",
                    "Aggregate command a service method delegates to, as a one element list: `[{aggregate, entity, command, crudMethod}]` (null values when not found).",
                    a -> ZDLFindUtils.findAggregateCommandsForMethod(a.map(1), a.map(0))),
            of("isAggregateRoot", "entityName, zdl", "boolean", "True if the entity is the root of an aggregate.",
                    a -> ZDLFindUtils.isAggregateRoot(a.map(1), a.string(0))),
            of("isMethodPaginated", "method", "boolean", "True if the method has `@paginated`.",
                    a -> ZDLFindUtils.isMethodPaginated(a.map(0))),
            of("methodOptionOccurrences", "method, optionName", "List<Object>",
                    "Values of every occurrence of a method option (`@listener` may appear several times).",
                    a -> ZDLFindUtils.methodOptionOccurrences(a.map(0), a.string(1))),
            of("findServiceName", "entityName, zdl", "String", "Name of the service exposing the entity (`for (Entity)`), or null.",
                    a -> ZDLFindUtils.findServiceName(a.string(0), a.map(1))),
            of("findServiceMethod", "operationId, zdl", "Map", "Service method by name or `operationId` option, or null.",
                    a -> ZDLFindUtils.findServiceMethod(a.string(0), a.map(1))),
            of("findDependentEntities", "entityName, zdl", "List<String>", "The entity name followed by the entities/enums referenced by its fields and relationships.",
                    a -> ZDLFindUtils.findDependentEntities(a.map(1), a.string(0))),
            of("paginatedEntities", "zdl", "List<String>", "Entities returned by `@paginated` methods.",
                    a -> ZDLFindUtils.findAllPaginatedEntities(a.map(0))),
            of("entitiesReturnedAsList", "zdl", "List<String>", "Entities returned as arrays by service methods.",
                    a -> ZDLFindUtils.findAllEntitiesReturnedAsList(a.map(0))),
            of("methodRole", "method, service, zdl", "String",
                    "What the method is for a UI: `list`, `create`, `get`, `delete`, `update`, `action` or `other` (see [Roles](#roles-of-the-methods)).",
                    a -> ZDLMethodRoleUtils.methodRole(a.map(0), a.map(1), a.map(2))),
            of("actionName", "method, service, zdl", "String",
                    "Action in kebab-case: the end of the HTTP path after its last `{variable}` (`/{id}/void` -> `void`), else the method name without the aggregate (`pauseSubscription` -> `pause`).",
                    a -> ZDLMethodRoleUtils.actionName(a.map(0), a.map(1), a.map(2))),
            of("transitionFrom", "method", "List<String>", "The `from` states of its `@transition`, always a list; empty when any state is valid.",
                    a -> ZDLMethodRoleUtils.transitionFrom(a.map(0))),
            of("methodErrors", "method", "List<Map>",
                    "Errors of the method union: `[{name, output, exceptionName, commit}]`, `output` true when an `output` of that name holds the error data, `commit` true when in `@commitOn`. Empty when none.",
                    a -> ZDLCommandResultUtils.methodErrors(a.map(0))),
            of("allErrors", "zdl", "List<Map>",
                    "Distinct errors of every service method: `[{name, output, exceptionName, outputEntity}]` (`outputEntity` null for an error with a message only).",
                    a -> ZDLCommandResultUtils.findAllErrors(a.map(0))),
            of("exceptionClassName", "errorName, hasOutput?", "String",
                    "`<Error>Exception`, unless the name already ends in `Exception`, or in `Error` for an error with no output (an output named `*Error` gets `*ErrorException`, not the DTO name).",
                    a -> ZDLCommandResultUtils.exceptionClassName(a.string(0), a.size() > 1 && Boolean.TRUE.equals(a.get(1)))),
            of("commitOnExceptions", "method", "List<String>", "Exception class names of the method `@commitOn` errors (no rollback).",
                    a -> ZDLCommandResultUtils.commitOnExceptions(a.map(0))),
            of("isBlobReturnType", "method", "boolean",
                    "True for a single (not array) `Blob`, `AnyBlob` or `ImageBlob` return: served as a binary download.",
                    a -> ZDLCommandResultUtils.isBlobReturnType(a.map(0))),
            of("errorHttpStatus", "method, errorName", "int",
                    "HTTP status of a method error: `errors: { Name: 409 }` on the method HTTP annotation, else 422.",
                    a -> ZDLCommandResultUtils.errorHttpStatus(a.map(0), a.string(1))),
            of("errorHandlers", "zdl, operations?", "List<Map>",
                    "One exception handler entry per distinct error: `[{name, output, exceptionName, outputEntity, status}]`, from the methods of `operations` (by `operationId`) or every service method; the first method declaring an error sets its status. Empty when none (falsy in `#if`).",
                    a -> ZDLCommandResultUtils.errorHandlers(a.map(0), a.size() > 1 && a.get(1) != null ? (List) a.list(1) : null)),
            of("isPrimitiveReturnType", "method, zdl", "boolean",
                    "True when the method returns a standard field type (`Long`, `Boolean`, ...), not an entity, input, output, enum or event.",
                    a -> ZDLCommandResultUtils.isPrimitiveReturnType(a.map(0), a.map(1))),
            of("methodRules", "method, zdl", "List<Map>",
                    "Business rules the method names in `@rules(...)` (and deprecated `@policy(...)`), in that order, no duplicates: `[{name, aggregate, value}]`, `aggregate` only when the rules block has a name. Empty when none.",
                    a -> ZDLRuleUtils.methodRules(a.map(0), a.map(1))),
            of("typeRules", "typeName, zdl", "List<Map>",
                    "Business rules of an entity, input or output: those of `rules (Type)`, then those that the type and its fields name in `@rules(...)`, no duplicates, shape of `methodRules`. Empty for a name that is not in the model.",
                    a -> ZDLRuleUtils.typeRules(a.string(0), a.map(1))),
            of("ruleRef", "rule, zdlFile, targetFolder", "String",
                    "Reference to a rule for `@ref` comments: `<path of the ZDL>#rules.<Name>.<rule>` (`#rules.<rule>` in a block without a name), the path relative to the generated project, never absolute. `zdlFile` and `targetFolder` are in the template context.",
                    a -> ZDLRuleUtils.ruleRef(a.map(0), a.string(1), a.string(2))),
            of("ruleText", "rule", "String",
                    "Text of a rule in one line, for a line comment; print it with `{{{ }}}`.",
                    a -> ZDLRuleUtils.ruleText(a.map(0))),
            of("httpOption", "method", "Map", "HTTP option of a method: `{httpMethod, httpOptions: {path, params, ...}}` (from `@get`, `@post`, `@put`, `@patch`, `@delete`), or null.",
                    a -> ZDLHttpUtils.getHttpOption(a.map(0))),
            of("operation", "method, zdl", "Map",
                    "OpenAPI operation of the method, in the documents the model provides (`openapi(provider)`), by `operationId` as in the OpenAPI slots, plus `path` and `httpMethod`; or null.",
                    a -> ZDLHttpUtils.findOperation(a.map(0), a.map(1))),
            of("httpPath", "method", "String", "Path of the method HTTP option (`\"\"` if none).",
                    a -> ZDLHttpUtils.getPathFromMethod(a.map(0))),
            of("pathParams", "method", "List<String>", "Names of the `{params}` of the method HTTP path.",
                    a -> ZDLHttpUtils.getPathParamsFromMethod(a.map(0))),
            of("queryParams", "method, zdl", "List<Map>",
                    "Query params of a method (`params` of its HTTP option, plus parameter entity fields for GET/file upload): `[{name, type, format, description, isArray}]`.",
                    a -> ZDLHttpUtils.getQueryParamsAsObject(a.map(0), a.map(1))),
            of("requestBodyType", "method, zdl", "String", "Request body type of a method (the inner type for `@inline` inputs), or null.",
                    a -> ZDLHttpUtils.getRequestBodyType(a.map(0), a.map(1))),
            of("httpMethodParameters", "operation, modelNamePrefix?, modelNameSuffix?", "List<Map>",
                    "Java parameters of an OpenAPI operation (path/query/header params sorted required first, multipart properties, then the request body): `[{type, name}]`.",
                    a -> pairs(ZDLHttpUtils.methodParameters(a.map(0), a.string(1, ""), a.string(2, "")))),
            of("listenerGroups", "zdl, options?", "List<Map>",
                    "Service methods with `@listener`, grouped by consumed channel (as the SDK listener generators see them).",
                    a -> ZDLListenerUtils.listenerGroups(a.map(0), a.size() > 1 && a.get(1) != null ? a.map(1) : Map.of())));

    @Override
    public String id() {
        return "zdl";
    }

    @Override
    public String description() {
        return "ZDL model queries (find, HTTP, listeners) and jsonPath";
    }

    @Override
    public List<HelperFunction> functions() {
        return FUNCTIONS;
    }

    private static List<Map<String, Object>> pairs(List<? extends org.apache.commons.lang3.tuple.Pair<String, String>> pairs) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (var pair : pairs) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", pair.getLeft());
            item.put("name", pair.getRight());
            result.add(item);
        }
        return result;
    }
}
