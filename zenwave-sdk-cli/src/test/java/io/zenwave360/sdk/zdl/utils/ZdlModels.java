package io.zenwave360.sdk.zdl.utils;

import java.io.IOException;
import java.util.Map;

import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.processors.ZDLProcessor;
import io.zenwave360.sdk.utils.JSONPath;

/** ZDL text to the model that the templates see. */
public class ZdlModels {

    public static Map<String, Object> parse(String zdl) {
        try {
            return (Map<String, Object>) new ZDLProcessor().process(new ZDLParser().withContent(zdl).parse()).get("zdl");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Map<String, Object> service(Map<String, Object> zdl, String service) {
        return JSONPath.get(zdl, "$.services." + service);
    }

    public static Map<String, Object> method(Map<String, Object> zdl, String service, String method) {
        return JSONPath.get(zdl, "$.services." + service + ".methods." + method);
    }
}
