package io.zenwave360.sdk.templating.libraries;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** {@link HelperLibrary} instances available on the classpath ({@link ServiceLoader}), by id. */
public final class HelperLibraries {

    private static final Logger log = LoggerFactory.getLogger(HelperLibraries.class);

    private HelperLibraries() {}

    /**
     * Libraries found with the thread context class loader and this class's loader, by id (first wins on duplicate ids,
     * logged). Not cached: the classpath may change between runs (Maven plugin dependencies, tests).
     */
    public static Map<String, HelperLibrary> available() {
        Map<String, HelperLibrary> libraries = new LinkedHashMap<>();
        Set<ClassLoader> loaders = new LinkedHashSet<>();
        if (Thread.currentThread().getContextClassLoader() != null) {
            loaders.add(Thread.currentThread().getContextClassLoader());
        }
        loaders.add(HelperLibraries.class.getClassLoader());
        for (ClassLoader loader : loaders) {
            try {
                for (HelperLibrary library : ServiceLoader.load(HelperLibrary.class, loader)) {
                    add(libraries, library);
                }
            } catch (ServiceConfigurationError e) {
                log.warn("cannot load helper libraries: {}", e.getMessage());
            }
        }
        return Collections.unmodifiableMap(libraries);
    }

    private static void add(Map<String, HelperLibrary> libraries, HelperLibrary library) {
        String id = library.id();
        if (id == null || !HelperLibrary.ID.matcher(id).matches()) {
            log.warn("helper library {}: invalid id '{}' (ignored)", library.getClass().getName(), id);
            return;
        }
        HelperLibrary previous = libraries.get(id);
        if (previous == null) {
            libraries.put(id, library);
        } else if (previous.getClass() != library.getClass()) {
            log.warn("helper library '{}': {} ignored, {} already provides it", id, library.getClass().getName(), previous.getClass().getName());
        }
    }

    /** The library with this id, or null. */
    public static HelperLibrary find(String id) {
        return available().get(id);
    }
}
