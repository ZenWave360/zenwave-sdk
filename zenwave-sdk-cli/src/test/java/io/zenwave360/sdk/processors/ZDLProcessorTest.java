package io.zenwave360.sdk.processors;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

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

    /** Chains of @copy do not depend on the order of the declarations. */
    @Test
    public void testProcessZDL_CopyChainDeclaredBeforeItsBases() throws Exception {
        for (String type : List.of("entity", "input", "output", "event")) {
            var zdl = """
                    @copy(B)
                    TYPE A {
                        a String
                    }

                    @copy(C)
                    TYPE B {
                        b String
                    }

                    TYPE C {
                        c String required
                    }
                    """.replace("TYPE", type);
            var model = new ZDLProcessor().process(new ZDLParser().withContent(zdl).parse());
            var section = "event".equals(type) ? "events" : "allEntitiesAndEnums";
            Map<String, Object> fields = JSONPath.get(model, "$.zdl." + section + ".A.fields");
            Assertions.assertEquals(List.of("c", "b", "a"), List.copyOf(fields.keySet()), type);
        }
    }

    /** The parser copies nothing from a type that does not exist: the processor says so. */
    @Test
    public void testProcessZDL_CopyOfUnknownTypeIsLogged() throws Exception {
        var logger = (Logger) LoggerFactory.getLogger(ZDLProcessor.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            new ZDLProcessor().process(new ZDLParser().withContent("""
                    @copy(Missing)
                    input A {
                        a String
                    }

                    @copy(A)
                    event B {
                    }
                    """).parse());
        } finally {
            logger.detachAppender(appender);
        }
        Assertions.assertEquals(List.of("Error Processing @copy(Missing) in inputs A"),
                appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
    }
}
