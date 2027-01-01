package io.zenwave360.sdk.plugins;

import java.nio.file.Files;
import java.nio.file.Path;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.options.PersistenceType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The rules a command names are TODOs of its implementation, each with a reference to the rule in the ZDL. */
public class BackendApplicationRuleRefsTest {

    @ParameterizedTest
    @EnumSource(PersistenceType.class)
    public void rulesAreTodosWithTheirReference(PersistenceType persistence) throws Exception {
        String target = "target/zdl/rule-refs/" + persistence;
        new MainGenerator().generate(new BackendApplicationDefaultPlugin()
                .withZdlFile("src/test/resources/rules/bookings.zdl")
                .withTargetFolder(target)
                .withOption("basePackage", "io.zenwave360.example")
                .withOption("persistence", persistence)
                .withOption("forceOverwrite", true)
                .withOption("haltOnFailFormatting", true));
        String zdl = "../../../../src/test/resources/rules/bookings.zdl#rules.";
        String service = Files.readString(Path.of(target, "src/main/java/io/zenwave360/example/core/application/BookingServiceImpl.java"));
        for (String rule : new String[] {"Booking.oneSlotPerBooking", "Booking.cancelBefore24h", "everythingIsAudited"}) {
            String name = rule.substring(rule.indexOf('.') + 1);
            Assertions.assertTrue(service.matches("(?s).*// TODO: rule " + name + ": .*// @ref " + java.util.regex.Pattern.quote(zdl + rule) + "\\R.*"), service);
        }
        Assertions.assertEquals(3, service.split("@ref ", -1).length - 1, service);
        String aggregate = Files.readString(Path.of(target, "src/main/java/io/zenwave360/example/core/domain/SlotAggregate.java"));
        Assertions.assertTrue(aggregate.contains("// @ref " + zdl + "everythingIsAudited"), aggregate);
    }
}
