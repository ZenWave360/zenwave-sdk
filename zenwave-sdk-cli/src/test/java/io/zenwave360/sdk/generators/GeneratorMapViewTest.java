package io.zenwave360.sdk.generators;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class GeneratorMapViewTest {

    public static class SampleGenerator {
        public String sourceProperty = "zdl";
        public int counter = 0;
        private String hidden = "secret";
        public static String STATIC_FIELD = "static";

        public String getIdJavaType() {
            return "java.lang.String";
        }

        public boolean isEnabled() {
            return true;
        }

        public String getFailing() {
            throw new IllegalStateException("boom");
        }

        public String getWithArg(String arg) {
            return arg;
        }

        public void getVoid() {
        }

        public String getHiddenValue() {
            return hidden;
        }

        public String getSourceProperty() {
            return "getter-should-not-override-field";
        }
    }

    @Test
    void exposes_public_fields_and_no_arg_getters() {
        var view = new GeneratorMapView(new SampleGenerator());

        Assertions.assertEquals("zdl", view.get("sourceProperty"));
        Assertions.assertEquals(0, view.get("counter"));
        Assertions.assertEquals("java.lang.String", view.get("idJavaType"));
        Assertions.assertEquals(true, view.get("enabled"));
        Assertions.assertEquals("secret", view.get("hiddenValue"));
    }

    @Test
    void excludes_private_static_getClass_and_non_getter_methods() {
        var view = new GeneratorMapView(new SampleGenerator());

        Assertions.assertFalse(view.containsKey("hidden"));
        Assertions.assertFalse(view.containsKey("STATIC_FIELD"));
        Assertions.assertFalse(view.containsKey("class"));
        Assertions.assertFalse(view.containsKey("withArg"));
        Assertions.assertFalse(view.containsKey("void"));
    }

    @Test
    void public_field_wins_over_getter_with_same_key() {
        var view = new GeneratorMapView(new SampleGenerator());

        Assertions.assertEquals("zdl", view.get("sourceProperty"));
    }

    @Test
    void getter_exceptions_yield_null() {
        var view = new GeneratorMapView(new SampleGenerator());

        Assertions.assertTrue(view.containsKey("failing"));
        Assertions.assertNull(view.get("failing"));
    }

    @Test
    void missing_keys_are_null_and_not_contained() {
        var view = new GeneratorMapView(new SampleGenerator());

        Assertions.assertNull(view.get("nope"));
        Assertions.assertFalse(view.containsKey("nope"));
        Assertions.assertNull(view.get(42));
    }

    @Test
    void is_read_only() {
        var view = new GeneratorMapView(new SampleGenerator());

        Assertions.assertThrows(UnsupportedOperationException.class, () -> view.put("x", "y"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> view.remove("counter"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> view.entrySet().clear());
    }

    @Test
    void values_are_evaluated_lazily_on_access() {
        var calls = new AtomicInteger();
        var generator = new Object() {
            public String getCounted() {
                calls.incrementAndGet();
                return "value";
            }
        };

        var view = new GeneratorMapView(generator);
        Assertions.assertEquals(0, calls.get());

        Assertions.assertEquals("value", view.get("counted"));
        Assertions.assertEquals(1, calls.get());
    }

    @Test
    void null_generator_yields_empty_view() {
        var view = new GeneratorMapView(null);

        Assertions.assertTrue(view.isEmpty());
    }
}
