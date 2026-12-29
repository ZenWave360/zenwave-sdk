package io.zenwave360.sdk.processors;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import io.zenwave360.sdk.parsers.ZDLParser;
import io.zenwave360.sdk.utils.JSONPath;

public class ZDLProcessorTest {

    private Map<String, Object> loadZDL(String resource) throws IOException {
        Map<String, Object> model = new ZDLParser().withZdlFile(resource).parse();
        return new ZDLProcessor().process(model);
    }

    @Test
    public void testProcessZDL_CopyAnnotation() throws Exception {
        var model = loadZDL("classpath:io/zenwave360/sdk/resources/zdl/customer-address.zdl");
        var attachmentInput = JSONPath.get(model, "$.zdl.inputs.AddressInputCopy", Map.of());
        var fields = JSONPath.get(attachmentInput, "$.fields", Map.of());
        Assertions.assertNotNull(fields);
        Assertions.assertEquals(5, fields.size());
        var customerEventFields = JSONPath.get(model, "$.zdl.events.CustomerEvent.fields", Map.of());
        Assertions.assertNotNull(customerEventFields);
        Assertions.assertTrue(customerEventFields.size() > 1);
    }

    @Test
    public void testProcessZDL_ProcessAsyncMethods() throws Exception {
        var model = loadZDL("classpath:io/zenwave360/sdk/zdl/async-methods.zdl");
        var methods = JSONPath.get(model, "$.zdl.services.SomeEntityService.methods", Map.of());
        Assertions.assertNotNull(methods);
        Assertions.assertEquals(4, methods.size());
        var syncMethods = JSONPath.get(model, "$.zdl.services.SomeEntityService.methods[*][?(!@.options.async)]", List.of());
        Assertions.assertNotNull(syncMethods);
        Assertions.assertEquals(2, syncMethods.size());
    }

    @Test
    public void testProcessZDL_EntityForId() throws Exception {
        var model = loadZDL("classpath:io/zenwave360/sdk/resources/zdl/natural-ids.zdl");
        var attachmentInput = JSONPath.get(model, "$.zdl.inputs.AddressInputCopy", Map.of());
    }

    @Test
    public void testProcessZDL_EntityForIdOnMethodsWithoutReturnType() throws Exception {
        var model = loadZDL("classpath:io/zenwave360/sdk/zdl/entity-for-id.zdl");
        var methods = "$.zdl.services.CustomerService.methods.";
        Assertions.assertEquals("Customer", JSONPath.get(model, methods + "removeWithEvents.entity"));
        Assertions.assertEquals("Customer", JSONPath.get(model, methods + "removeWithoutReturn.entity"));
        Assertions.assertEquals("Customer", JSONPath.get(model, methods + "getSummary.entity"));
        Assertions.assertEquals("Address", JSONPath.get(model, methods + "getAddress.entity"));
    }

    /** Events with @skip are the base of others with @copy, and nothing else. */
    @Test
    public void testProcessZDL_SkippedEvents() throws Exception {
        var model = loadZDL("classpath:io/zenwave360/sdk/resources/zdl/skip-annotation.zdl");
        Assertions.assertEquals(java.util.Set.of("MemberApproved", "MemberRejected"), JSONPath.get(model, "$.zdl.events", Map.of()).keySet());
        Assertions.assertEquals(java.util.Set.of("memberId", "reason"), JSONPath.get(model, "$.zdl.events.MemberApproved.fields", Map.of()).keySet());
        var methods = "$.zdl.services.MembersService.methods.";
        Assertions.assertEquals(List.of(List.of("MemberApproved")), JSONPath.get(model, methods + "registerMember.withEvents"));
        Assertions.assertEquals(List.of("MemberRejected"), JSONPath.get(model, methods + "rejectMember.withEvents"));
        Assertions.assertEquals(List.of(), JSONPath.get(model, methods + "touchMember.withEvents"));
    }
}
