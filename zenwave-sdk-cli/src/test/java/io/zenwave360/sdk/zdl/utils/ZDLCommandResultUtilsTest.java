package io.zenwave360.sdk.zdl.utils;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.processors.ZDLProcessor;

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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> paymentsZdl() throws IOException {
        Map<String, Object> model = new ZDLParser().withZdlFile("classpath:io/zenwave360/sdk/resources/zdl/payments-command-outcomes.zdl").parse();
        return (Map<String, Object>) new ZDLProcessor().process(model).get("zdl");
    }

    /** spec:dsl-kotlin/command-outcomes#co-r15: handler entries from every service method, or from the given operations only. */
    @Test
    public void errorHandlers() throws IOException {
        var zdl = paymentsZdl();
        var all = ZDLCommandResultUtils.errorHandlers(zdl, null);
        Assertions.assertEquals(List.of("VoidFailed", "PaymentNotFound", "NotCancellable"), all.stream().map(e -> e.get("name")).toList());
        Assertions.assertEquals(List.of(409, 404, 422), all.stream().map(e -> e.get("status")).toList());
        Assertions.assertEquals("VoidFailedException", all.get(0).get("exceptionName"));
        Assertions.assertNotNull(all.get(0).get("outputEntity"));
        Assertions.assertNull(all.get(1).get("outputEntity"));
        Assertions.assertFalse(all.get(0).containsKey("commit"));

        var cancelOnly = ZDLCommandResultUtils.errorHandlers(zdl, List.of(Map.of("operationId", "cancel")));
        Assertions.assertEquals(List.of("NotCancellable"), cancelOnly.stream().map(e -> e.get("name")).toList());
        Assertions.assertEquals(List.of(), ZDLCommandResultUtils.errorHandlers(zdl, List.of(Map.of("operationId", "count"))));
        Assertions.assertEquals(List.of(), ZDLCommandResultUtils.errorHandlers(null, null));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void blobReturnAndErrorStatus() throws IOException {
        var zdl = paymentsZdl();
        var voidPayment = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) zdl.get("services")).get("PaymentService")).get("methods")).get("voidPayment");
        Assertions.assertEquals(409, ZDLCommandResultUtils.errorHttpStatus(voidPayment, "VoidFailed"));
        Assertions.assertEquals(422, ZDLCommandResultUtils.errorHttpStatus(voidPayment, "Other"));
        Assertions.assertTrue(ZDLCommandResultUtils.isBlobReturnType(Map.of("returnType", "Blob")));
        Assertions.assertFalse(ZDLCommandResultUtils.isBlobReturnType(Map.of("returnType", "Blob", "returnTypeIsArray", true)));
        Assertions.assertFalse(ZDLCommandResultUtils.isBlobReturnType(voidPayment));
    }
}
