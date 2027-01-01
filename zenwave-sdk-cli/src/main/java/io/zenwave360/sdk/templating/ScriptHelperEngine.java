package io.zenwave360.sdk.templating;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.github.jknack.handlebars.Context;
import com.github.jknack.handlebars.Helper;
import com.github.jknack.handlebars.Options;
import io.zenwave360.js.JsBudgetExceededException;
import io.zenwave360.js.JsEngine;
import io.zenwave360.js.JsException;
import io.zenwave360.js.JsFunctionHandle;
import io.zenwave360.js.JsHostFunction;
import io.zenwave360.sdk.templating.libraries.HelperFunction;
import io.zenwave360.sdk.templating.libraries.HelperLibraries;
import io.zenwave360.sdk.templating.libraries.HelperLibrary;

/**
 * JS helpers for templates, run by the sandboxed js-interpreter-kmp (no I/O, no Java access, step/time budget per call).
 * Sources are template set {@code helpers:} files or inline {@code {{{{js}}}}...{{{{/js}}}}} blocks of a {@code .hbs}.
 * Every top-level {@code function} whose name does not start with {@code _} is a helper of the same name, called as
 * {@code name(...params, options)} with {@code this} = the current context (Handlebars.js style; not available in arrow
 * functions), params = only those written in the template, and {@code options.hash}, {@code options.name},
 * {@code options.data.root} (root model). Model {@code Map}/{@code List} values are passed as live read-only views
 * (no copy). Results come back as host values: JS arrays/Sets as {@code List}, objects as {@code Map}.
 * One instance per Handlebars engine (single threaded); {@code helpers:} sources share one global scope, in order (later
 * definitions win); each helper is resolved to the function handle of its last definition.
 * Helper libraries ({@link HelperLibrary}) listed in {@code helpers:} are installed first as mutable objects under the
 * reserved global {@value #HELPERS_GLOBAL} ({@code helpers.java}, {@code helpers.zdl}...), never as globals of their own, so
 * a parameter named like a library ({@code zdl}, the model) does not hide it. Their members are host functions; a source
 * may reassign a member ({@code helpers.java.fieldType = ...}), and the Handlebars helper {@code <id>.<function>}
 * ({@link #libraryHelper}) calls the current member at call time.
 * Inline blocks of a template are evaluated by {@link #inlineHelpers} in their own scope.
 */
public final class ScriptHelperEngine {

    private static final Logger log = LoggerFactory.getLogger(ScriptHelperEngine.class);

    /** The reserved global holding the helper libraries by id. */
    public static final String HELPERS_GLOBAL = "helpers";

    private static final Pattern NOT_DEFINED = Pattern.compile("\\b([A-Za-z_$][\\w$]*) is not defined");

    /** Loop iterations + calls per helper call (and per source evaluation). */
    public static final long MAX_STEPS = 1_000_000;
    /** Wall clock per helper call (and per source evaluation). */
    public static final long TIMEOUT_MILLIS = 5_000;

    /** A JS source; {@code name} (file path) is used in error messages and as JS source name. */
    public record Script(String name, String source) {}

    private static final Pattern JS_BLOCK = Pattern.compile("\\{\\{\\{\\{\\s*js\\s*}}}}(.*?)\\{\\{\\{\\{/\\s*js\\s*}}}}(\\r?\\n)?", Pattern.DOTALL);
    private static final Pattern JS_BLOCK_START = Pattern.compile("\\{\\{\\{\\{\\s*js[\\s}]");

    private final JsEngine engine = newEngine();
    /** Helper name -> source name of its winning (last) definition. */
    private final Map<String, String> functions = new LinkedHashMap<>();
    /** Helper name -> function, resolved once after the source defining it is evaluated (later sources win). */
    private final Map<String, JsFunctionHandle> handles = new LinkedHashMap<>();
    /** Active libraries by id. */
    private final Map<String, HelperLibrary> libraries = new LinkedHashMap<>();
    /** Library id -> function name -> the host function installed as the library object member. */
    private final Map<String, Map<String, JsHostFunction>> libraryFunctions = new LinkedHashMap<>();
    /** Overrides found while loading (later definitions winning over earlier ones), as {@code file: what}. */
    private final List<String> overrides = new ArrayList<>();
    private final Set<String> overriddenMembers = new HashSet<>();

    private ScriptHelperEngine() {}

    /**
     * Evaluates the scripts in order in one engine.
     *
     * @throws ScriptHelperException on syntax/runtime errors of a source
     */
    public static ScriptHelperEngine load(List<Script> scripts) {
        return load(scripts, List.of());
    }

    /**
     * Installs the libraries (one global object each, named by the library id), then evaluates the scripts in order in one
     * engine. Later definitions win: a function redefined by a later script, or a library member reassigned by a script
     * ({@code java.fieldType = function (field) {...}}), is an override (see {@link #overrides()}).
     *
     * @throws ScriptHelperException on syntax/runtime errors of a source or a function named like a library
     */
    public static ScriptHelperEngine load(List<Script> scripts, List<HelperLibrary> libraries) {
        List<String> errors = new ArrayList<>();
        ScriptHelperEngine helpers = load(scripts, libraries, errors);
        if (!errors.isEmpty()) {
            throw new ScriptHelperException(String.join("; ", errors));
        }
        return helpers;
    }

    /**
     * Problems of the scripts (syntax and top-level runtime errors as {@code file:line:column: Error: message}, functions
     * named like a library); empty if none.
     */
    public static List<String> check(List<Script> scripts) {
        return check(scripts, List.of());
    }

    /** As {@link #check(List)}, with the libraries installed first. */
    public static List<String> check(List<Script> scripts, List<HelperLibrary> libraries) {
        List<String> errors = new ArrayList<>();
        load(scripts, libraries, errors);
        return errors;
    }

    /** Loads collecting the problems into {@code errors} (sources with errors are skipped). */
    public static ScriptHelperEngine load(List<Script> scripts, List<HelperLibrary> libraries, List<String> errors) {
        ScriptHelperEngine helpers = new ScriptHelperEngine();
        installHelpersGlobal(helpers.engine);
        for (HelperLibrary library : libraries) {
            helpers.install(library);
        }
        for (Script script : scripts) {
            List<String> declared = new ArrayList<>();
            String error = evaluate(script, declared, libraries);
            if (error != null) {
                errors.add(error);
                continue;
            }
            boolean clash = false;
            for (String name : declared) {
                if (HELPERS_GLOBAL.equals(name)) {
                    errors.add(reservedName(script.name(), name));
                    clash = true;
                } else if (helpers.libraries.containsKey(name)) {
                    errors.add(script.name() + ": function '" + name + "' is named like the helper library '" + name + "': rename it");
                    clash = true;
                }
            }
            if (clash) {
                continue;
            }
            try {
                helpers.engine.eval(script.source(), script.name());
            } catch (JsException e) {
                errors.add(describe(e)); // top-level code using another source
                continue;
            }
            if (!helpers.helpersGlobalIntact()) {
                errors.add(script.name() + ": replaces the reserved global '" + HELPERS_GLOBAL + "' (helper libraries live there): rename it");
                installHelpersGlobal(helpers.engine);
                helpers.libraries.values().forEach(library -> helpers.libraryFunctions.put(library.id(), install(helpers.engine, library)));
                continue;
            }
            for (String name : declared) {
                String previous = helpers.functions.get(name);
                if (previous != null) {
                    helpers.overrides.add(script.name() + ": function '" + name + "' overrides the one in " + previous);
                    log.info("JS helpers: {}: function '{}' overrides the one in {}", script.name(), name, previous);
                }
                helpers.functions.put(name, script.name());
                JsFunctionHandle handle = helpers.engine.getFunction(name);
                if (handle != null) {
                    helpers.handles.put(name, handle);
                }
            }
            helpers.detectLibraryOverrides(script.name());
        }
        return helpers;
    }

    /** Installs a library as the global object {@code id}, its members the library host functions. */
    private void install(HelperLibrary library) {
        libraries.put(library.id(), library);
        libraryFunctions.put(library.id(), install(engine, library));
    }

    /** Defines the reserved global {@value #HELPERS_GLOBAL} as an empty object. */
    private static void installHelpersGlobal(JsEngine engine) {
        engine.eval("var " + HELPERS_GLOBAL + " = {};", "<helper libraries>");
    }

    /** True if {@value #HELPERS_GLOBAL} is still an object holding every installed library. */
    private boolean helpersGlobalIntact() {
        return engine.get(HELPERS_GLOBAL) instanceof Map<?, ?> holder && holder.keySet().containsAll(libraries.keySet());
    }

    /** The current library object {@code helpers.<id>}, or null. */
    private Object libraryObject(String id) {
        return libraryObject(engine, id);
    }

    private static Object libraryObject(JsEngine engine, String id) {
        return engine.get(HELPERS_GLOBAL) instanceof Map<?, ?> holder ? holder.get(id) : null;
    }

    /** The JS function put in the place of a library function, or null: for the library functions that call it from Java. */
    private static Function<Object, Object> override(JsEngine engine, String id, Map<String, JsHostFunction> members, String function) {
        Object current = libraryObject(engine, id) instanceof Map<?, ?> object ? object.get(function) : null;
        return current instanceof JsFunctionHandle handle && current != members.get(function) ? value -> handle.callRaw(value) : null;
    }

    private static String reservedName(String file, String name) {
        return file + ": function '" + name + "' uses the reserved name '" + HELPERS_GLOBAL + "' (helper libraries live there): rename it";
    }

    /** Installs {@code library} as {@code helpers.<id>} in {@code engine}; returns its member host functions by name. */
    private static Map<String, JsHostFunction> install(JsEngine engine, HelperLibrary library) {
        String id = library.id();
        Map<String, JsHostFunction> members = new LinkedHashMap<>();
        String holder = "__zwLibrary_" + id;
        String object = HELPERS_GLOBAL + "." + id;
        StringBuilder js = new StringBuilder(object).append(" = {};\n");
        for (HelperFunction function : library.functions()) {
            members.put(function.name(), args -> function.invoke(id, args, name -> override(engine, id, members, name)));
            js.append(object).append('.').append(function.name()).append(" = ").append(holder).append('.').append(function.name()).append(";\n");
        }
        engine.put(holder, new LinkedHashMap<>(members));
        engine.eval(js.toString(), "<helper library " + id + ">");
        engine.remove(holder);
        return members;
    }

    /** Library members reassigned by {@code file} are recorded as overrides (once per member). */
    private void detectLibraryOverrides(String file) {
        libraryFunctions.forEach((id, members) -> {
            Object object = libraryObject(id);
            if (!(object instanceof Map<?, ?> current)) {
                if (overriddenMembers.add(id)) {
                    overrides.add(file + ": replaces the helper library object '" + HELPERS_GLOBAL + "." + id + "'");
                }
                return;
            }
            members.forEach((name, original) -> {
                String key = id + "." + name;
                if (current.get(name) != original && overriddenMembers.add(key)) {
                    overrides.add(file + ": overrides library function " + key);
                    log.info("JS helpers: {}: overrides library function {}", file, key);
                }
            });
        });
    }

    /** Helper names (top-level functions not starting with {@code _}) by source name of the winning definition. */
    public Map<String, String> helperNames() {
        return Collections.unmodifiableMap(functions);
    }

    /** Overrides found while loading: a function redefined by a later source, a library function reassigned. */
    public List<String> overrides() {
        return Collections.unmodifiableList(overrides);
    }

    /** Active libraries, in load order. */
    public List<HelperLibrary> libraries() {
        return List.copyOf(libraries.values());
    }

    /**
     * The Handlebars helper {@code <libraryId>.<function>}: calls the current member of the library object at call time, so
     * a JS override ({@code helpers.java.fieldType = function (field) {...}}) applies; the original member is called directly in
     * Java. Params: only those written in the template (no options, hash ignored); {@code this} = the current context.
     */
    public Helper<Object> libraryHelper(String libraryId, String function) {
        HelperLibrary library = libraries.get(libraryId);
        HelperFunction definition = library == null ? null
                : library.functions().stream().filter(f -> f.name().equals(function)).findFirst().orElse(null);
        if (definition == null) {
            throw new IllegalArgumentException("no helper library function " + libraryId + "." + function);
        }
        JsHostFunction original = libraryFunctions.get(libraryId).get(function);
        return (context, options) -> callLibrary(libraryId, definition, original, context, options);
    }

    private synchronized Object callLibrary(String libraryId, HelperFunction definition, JsHostFunction original, Object context, Options options) {
        String name = libraryId + "." + definition.name();
        List<Object> args = params(context, options);
        Object object = libraryObject(libraryId);
        Object member = object instanceof Map<?, ?> map ? map.get(definition.name()) : null;
        try {
            if (member == original) {
                return definition.invoke(libraryId, args, function -> override(engine, libraryId, libraryFunctions.get(libraryId), function));
            }
            if (member instanceof JsFunctionHandle handle) {
                return handle.callRawWithThis(toJs(options.context.model()), args.toArray());
            }
        } catch (IllegalArgumentException e) {
            throw new ScriptHelperException("helper '" + name + "': " + e.getMessage(), e);
        } catch (JsException e) {
            throw new ScriptHelperException("helper '" + name + "' (JS override): " + describe(e), e);
        }
        throw new ScriptHelperException("helper '" + name + "': " + name + " is not a function");
    }

    /**
     * Params written in the template. handlebars.java gives the first written param as {@code context} and the rest as
     * options.params; for {@code {{fn}}} (no params) {@code context} is the current context itself, so it is not a param.
     * {@link Context#PARAM_SIZE} (set by handlebars.java before each helper call) tells {@code {{fn method}}} with
     * {@code method} the current context from {@code {{fn}}}. It is context data: handlebars.java evaluates a first param
     * twice, so a subexpression there ({@code (fn (other))}) resets it to the inner count; a first param that is not the
     * current context is written anyway. Without the count, primitive contexts are always passed.
     */
    private static List<Object> params(Object context, Options options) {
        List<Object> args = new ArrayList<>();
        Object paramSize = options.data(Context.PARAM_SIZE);
        boolean written = options.params.length > 0 || context != options.context.model();
        if (paramSize instanceof Integer size) {
            written |= size > 0;
        } else {
            written |= context instanceof CharSequence || context instanceof Number || context instanceof Boolean;
        }
        if (written) {
            args.add(toJs(context));
            for (Object param : options.params) {
                args.add(toJs(param));
            }
        }
        return args;
    }

    /** The Handlebars helper calling the JS function {@code name}. */
    public Helper<Object> helper(String name) {
        return helper(name, functions.get(name), handles.get(name));
    }

    private Helper<Object> helper(String name, String file, JsFunctionHandle handle) {
        return (context, options) -> call(name, file, handle, context, options);
    }

    /**
     * Evaluates an inline script in its own scope (functions, {@code const}s and {@code _private} names do not reach the
     * globals, so two templates may define the same names). It still sees the globals of the loaded sources (set helpers).
     * Returns its helpers (top-level functions not starting with {@code _}) by name, in declaration order.
     *
     * @throws ScriptHelperException on syntax/runtime errors
     */
    public Map<String, Helper<Object>> inlineHelpers(Script script) {
        Map<String, JsFunctionHandle> scoped;
        try {
            scoped = engine.evalFunctions(script.source(), script.name());
        } catch (JsException e) {
            throw new ScriptHelperException(describe(e), e);
        }
        Map<String, Helper<Object>> result = new LinkedHashMap<>();
        for (String name : scoped.keySet()) {
            if (HELPERS_GLOBAL.equals(name)) {
                throw new ScriptHelperException(reservedName(script.name(), name));
            }
            if (libraries.containsKey(name)) {
                throw new ScriptHelperException(script.name() + ": function '" + name + "' is named like the helper library '" + name + "': rename it");
            }
        }
        scoped.forEach((name, handle) -> {
            if (!name.startsWith("_")) {
                result.put(name, helper(name, script.name(), handle));
            }
        });
        return result;
    }

    private synchronized Object call(String name, String file, JsFunctionHandle handle, Object context, Options options) {
        List<Object> args = params(context, options);
        Map<String, Object> hash = new LinkedHashMap<>();
        options.hash.forEach((key, value) -> hash.put(key, toJs(value)));
        Context root = options.context;
        while (root.parent() != null) {
            root = root.parent();
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("root", toJs(root.model()));
        Map<String, Object> jsOptions = new LinkedHashMap<>();
        jsOptions.put("hash", hash);
        jsOptions.put("name", name);
        jsOptions.put("data", data);
        args.add(jsOptions);
        try {
            return handle.callRawWithThis(toJs(options.context.model()), args.toArray());
        } catch (JsException e) {
            throw new ScriptHelperException("JS helper '" + name + "' (" + file + "): " + describe(e), e);
        }
    }

    /** Text of a JS failure: {@code source:line:column: Name: message}. */
    static String describe(JsException e) {
        StringBuilder text = new StringBuilder();
        if (e.getSourceName() != null) {
            text.append(e.getSourceName());
            if (e.getLine() > 0) {
                text.append(':').append(e.getLine()).append(':').append(e.getColumn());
            }
            text.append(": ");
        }
        if (e instanceof JsBudgetExceededException) {
            text.append("sandbox limit: ").append(e.getJsMessage()).append(" (max ").append(MAX_STEPS).append(" steps, ").append(TIMEOUT_MILLIS).append(" ms)");
        } else {
            String message = e.getJsMessage() != null ? e.getJsMessage() : e.getMessage();
            text.append(e.getJsErrorName() != null ? e.getJsErrorName() + ": " : "").append(message).append(libraryHint(message));
        }
        return text.toString();
    }

    /** A hint when {@code message} says a helper library id is not defined: libraries are not globals. */
    static String libraryHint(String message) {
        Matcher matcher = NOT_DEFINED.matcher(message == null ? "" : message);
        if (matcher.find() && HelperLibraries.find(matcher.group(1)) != null) {
            String id = matcher.group(1);
            return " (helper libraries are not globals: use " + HELPERS_GLOBAL + "." + id + ".<function>, with '" + id + "' listed in helpers:)";
        }
        return "";
    }

    /** Evaluates a script in a fresh engine; adds its helper names to {@code declared}; returns the error text or null. */
    private static String evaluate(Script script, List<String> declared, List<HelperLibrary> libraries) {
        JsEngine isolated = newEngine();
        try {
            installHelpersGlobal(isolated);
            libraries.forEach(library -> install(isolated, library));
            isolated.eval(script.source(), script.name());
        } catch (JsException e) {
            return describe(e);
        }
        isolated.functionNames().stream().filter(name -> !name.startsWith("_")).forEach(declared::add);
        return null;
    }

    private static JsEngine newEngine() {
        JsEngine engine = new JsEngine();
        engine.setMaxSteps(MAX_STEPS);
        engine.setTimeoutMillis(TIMEOUT_MILLIS);
        engine.setLogger(message -> log.info("[js] {}", message));
        return engine;
    }

    private static Object toJs(Object value) {
        if (value instanceof CharSequence chars && !(value instanceof String)) {
            return chars.toString(); // SafeString, StringBuilder
        }
        if (value instanceof Enum<?> constant) {
            return constant.name();
        }
        return value; // String, Boolean, Number, Map, List as live read-only views; other objects opaque
    }

    // ---- inline {{{{js}}}} blocks

    /** True if the template text contains a {@code {{{{js}}}}} block start. */
    public static boolean hasInlineScript(String template) {
        return template != null && JS_BLOCK_START.matcher(template).find();
    }

    /**
     * A template with its inline JS blocks: {@code template} has each block (and the line break right after it) replaced by a
     * handlebars comment keeping the line count; each script is prefixed with the newlines before its block so errors report
     * template lines.
     */
    public record InlineTemplate(String template, List<Script> scripts) {}

    /**
     * Extracts the {@code {{{{js}}}}...{{{{/js}}}}} blocks of a template; null if there is none.
     *
     * @throws ScriptHelperException if a block is not closed
     */
    public static InlineTemplate extractInline(String filename, String template) {
        if (!hasInlineScript(template)) {
            return null;
        }
        Matcher matcher = JS_BLOCK.matcher(template);
        StringBuilder text = new StringBuilder();
        List<Script> scripts = new ArrayList<>();
        int last = 0;
        while (matcher.find()) {
            text.append(template, last, matcher.start());
            String before = template.substring(0, matcher.start());
            String prefix = "\n".repeat((int) before.chars().filter(c -> c == '\n').count());
            scripts.add(new Script(filename, prefix + matcher.group(1)));
            text.append("{{!--").append("\n".repeat((int) matcher.group().chars().filter(c -> c == '\n').count())).append("--}}");
            last = matcher.end();
        }
        text.append(template.substring(last));
        if (hasInlineScript(text.toString())) {
            throw new ScriptHelperException(filename + ": {{{{js}}}} block is not closed with {{{{/js}}}}");
        }
        return new InlineTemplate(text.toString(), scripts);
    }

    /** A JS helper failure (syntax, runtime, sandbox limit), naming the helper and file. */
    public static class ScriptHelperException extends RuntimeException {
        public ScriptHelperException(String message) {
            super(message);
        }

        public ScriptHelperException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
