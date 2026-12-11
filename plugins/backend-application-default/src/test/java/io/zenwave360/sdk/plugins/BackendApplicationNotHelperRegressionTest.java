package io.zenwave360.sdk.plugins;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import io.zenwave360.sdk.MainGenerator;
import io.zenwave360.sdk.options.PersistenceType;
import io.zenwave360.sdk.options.ProgrammingStyle;

/**
 * `not` helper uses truthiness: `(not method.parameter)` in entities-methodBody.hbs must be false when the method
 * has an input parameter (previously any non-"true" string made `not` return true).
 */
public class BackendApplicationNotHelperRegressionTest {

    private static final String IMPL = "src/main/java/io/zenwave360/example/inventory/core/application/InventoryServiceImpl.java";

    private static String method(String source, String name) {
        String normalized = source.replaceAll("\s+", " ");
        int start = normalized.indexOf(" " + name + "(");
        Assertions.assertTrue(start >= 0, "missing method " + name);
        int end = normalized.indexOf("public ", start + 1);
        return normalized.substring(start, end < 0 ? normalized.length() : end).replace(" .", ".");
    }

    @Test
    public void lifecycleTransitionWithIdAndInputMapsInputOnlyWhenParameterPresent() throws Exception {
        String target = "target/zdl/not-helper-regression";
        new MainGenerator().generate(new BackendApplicationDefaultPlugin()
                .withZdlFile("classpath:zdl/transitions-without-id-entity.zdl")
                .withTargetFolder(target)
                .withOption("basePackage", "io.zenwave360.example.inventory")
                .withOption("persistence", PersistenceType.jpa)
                .withOption("style", ProgrammingStyle.imperative)
                .withOption("includeEmitEventsImplementation", true)
                .withOption("forceOverwrite", true)
                .withOption("haltOnFailFormatting", false));
        String impl = Files.readString(Path.of(target, IMPL));

        // paramId + parameter: input is mapped onto the existing entity
        String withInput = method(impl, "releaseReservation");
        Assertions.assertTrue(withInput.contains("inventoryServiceMapper.update(existingStockReservation, input);"), withInput);
        Assertions.assertTrue(withInput.contains("existingStockReservation.setStatus(ReservationStatus.RELEASED);"), withInput);
        Assertions.assertTrue(withInput.indexOf("ensureCanReleaseReservation") < withInput.indexOf("update(existing"), withInput);

        // paramId, no parameter: transition only, no mapper call
        String noInput = method(impl, "confirmReservation");
        Assertions.assertFalse(noInput.contains("inventoryServiceMapper.update"), noInput);
        Assertions.assertTrue(noInput.contains("StockReservationTransitions.ensureCanConfirmReservation(existingStockReservation);"), noInput);
        Assertions.assertTrue(noInput.contains("existingStockReservation.setStatus(ReservationStatus.CONFIRMED);"), noInput);
    }
}
