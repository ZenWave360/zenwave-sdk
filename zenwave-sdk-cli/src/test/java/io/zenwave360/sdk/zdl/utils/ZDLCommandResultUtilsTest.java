package io.zenwave360.sdk.zdl.utils;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/** spec:dsl-kotlin/command-outcomes#co-r12: exception class names. */
public class ZDLCommandResultUtilsTest {

    @Test
    public void exceptionClassName() {
        Assertions.assertEquals("VoidFailedException", ZDLCommandResultUtils.exceptionClassName("VoidFailed"));
        Assertions.assertEquals("GatewayException", ZDLCommandResultUtils.exceptionClassName("GatewayException", true));
        Assertions.assertEquals("GatewayError", ZDLCommandResultUtils.exceptionClassName("GatewayError", false));
        // an output named *Error keeps its DTO name, the exception gets the suffix
        Assertions.assertEquals("GatewayErrorException", ZDLCommandResultUtils.exceptionClassName("GatewayError", true));
    }

    @Test
    public void methodErrorsAndCommitOnUseOutputForName() {
        Map<String, Object> method = Map.of(
                "errors", List.of(Map.of("name", "GatewayError", "output", true), Map.of("name", "NotFoundError", "output", false)),
                "commitOn", List.of("GatewayError", "NotFoundError"));
        var errors = ZDLCommandResultUtils.methodErrors(method);
        Assertions.assertEquals("GatewayErrorException", errors.get(0).get("exceptionName"));
        Assertions.assertEquals("NotFoundError", errors.get(1).get("exceptionName"));
        Assertions.assertEquals(List.of("GatewayErrorException", "NotFoundError"), ZDLCommandResultUtils.commitOnExceptions(method));
    }
}
