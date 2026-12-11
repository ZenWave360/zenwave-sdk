package io.zenwave360.sdk.templating.libraries;

import java.util.List;

/** A third-party library found with ServiceLoader from the test classpath ({@code META-INF/services}). */
public class TestThirdPartyHelperLibrary implements HelperLibrary {

    @Override
    public String id() {
        return "quarkusTest";
    }

    @Override
    public List<HelperFunction> functions() {
        return List.of(HelperFunction.of("restPath", "path", "String", "Prefixes /api.", a -> "/api" + a.string(0)));
    }
}
