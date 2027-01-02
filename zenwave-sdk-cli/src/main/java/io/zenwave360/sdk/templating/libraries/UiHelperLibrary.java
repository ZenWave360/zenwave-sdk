package io.zenwave360.sdk.templating.libraries;

import static io.zenwave360.sdk.templating.libraries.HelperFunction.of;

import java.util.List;

import io.zenwave360.sdk.zdl.utils.ZDLFormUtils;
import io.zenwave360.sdk.zdl.utils.ZDLUiUtils;

/** {@code ui}: what the ZDL says of the screens of a service, as data for any framework (spec:flows/template-sets#ts-r10 to ts-r13, ts-r17). */
public class UiHelperLibrary implements HelperLibrary {

    private static final List<HelperFunction> FUNCTIONS = List.of(
            of("services", "zdl", "List<Map>", "Services with `@ui`, in the order of the model.", a -> ZDLUiUtils.services(a.map(0))),
            of("aggregate", "service, zdl", "Map", "Entity of the pages of a service: its first aggregate, or the root of it.",
                    a -> ZDLUiUtils.aggregate(a.map(0), a.map(1))),
            of("serviceName", "service", "String", "Name of a service without `Service`, for its files and its menu.",
                    a -> ZDLUiUtils.serviceName(a.map(0))),
            of("serviceTitle", "service, zdl", "String", "Name of the pages of a service: `Subscriptions`, or its own, `Staff desk`.",
                    a -> ZDLUiUtils.serviceTitle(a.map(0), a.map(1))),
            of("aggregateLabel", "service, zdl", "String", "Aggregate of a service in a text, `subscription`.",
                    a -> ZDLUiUtils.aggregateLabel(a.map(0), a.map(1))),
            of("statusField", "service, zdl", "String", "Field of the `@lifecycle` of the aggregate of a service, or null.",
                    a -> ZDLUiUtils.statusField(a.map(0), a.map(1))),
            of("key", "method, service, zdl", "List<Map>",
                    "Key of the page of a method, `[{name, type}]`: the id, with a null type, or the natural id fields; empty without an id.",
                    a -> ZDLUiUtils.key(a.map(0), a.map(1), a.map(2))),
            of("navigation", "method, service, zdl, pages?", "Map",
                    "Where a command goes, from its `@ui(onSuccess, onFailure)`, checked: `{onSuccess: {page, redirect, written, parts}, onFailure: [{error, exceptionName, page, redirect, written, parts}]}`. `pages`: `{list, details}`, which pages the service has; by default, by role.",
                    a -> ZDLUiUtils.navigation(a.map(0), a.map(1), a.map(2), a.map(3))),
            of("controlKind", "field", "String",
                    "Control of a field: its `@widget`, else `select`, `checkbox`, `number`, `decimal`, `date`, `datetime-local`, `time`, `textarea`, `file` or `text`.",
                    a -> ZDLUiUtils.controlKind(a.map(0))),
            of("formModel", "typeName, zdl", "Map",
                    "Form of an entity or an input: `{type, items, types}`, each item with `kind` (`field`, `values`, `ref`, `object`, `rows`), `name`, `required` and `validations`.",
                    a -> ZDLFormUtils.formModel(a.string(0), a.map(1), a.current("controlKind", ZDLUiUtils::controlKind))));

    @Override
    public String id() {
        return "ui";
    }

    @Override
    public String description() {
        return "Screens of the services with @ui: navigation, controls and forms, as data";
    }

    @Override
    public List<HelperFunction> functions() {
        return FUNCTIONS;
    }
}
