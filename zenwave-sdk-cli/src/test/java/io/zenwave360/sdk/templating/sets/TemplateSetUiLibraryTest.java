package io.zenwave360.sdk.templating.sets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.zenwave360.sdk.templating.HandlebarsEngine;
import io.zenwave360.sdk.zdl.utils.ZdlModels;

/** The functions of {@code zdl}, {@code naming} and {@code ui} from a template and from JS, and how a set redefines them (spec:flows/template-sets#ts-r15). */
class TemplateSetUiLibraryTest {

    private static final String MODEL = """
            @aggregate
            @lifecycle(field: status, initial: HELD)
            entity Booking {
                code String required
                status BookingStatus
                @rules(goodNotes)
                notes TextBlob
                payer Payer
            }
            enum BookingStatus { HELD, PAID }
            entity Payer { card String required }
            rules { goodNotes "Be nice" }
            @ui("/bookings")
            service BookingService for (Booking) {
                @paginated listBookings() Booking[]
                getBooking(id) Booking?
                @transition(from: HELD, to: PAID)
                @ui(onFailure: { Late: "bookingsList" })
                payBooking(id) Booking | Late
            }
            """;

    @TempDir
    Path tmp;

    private String render(String helpers, String template, String... files) throws IOException {
        Files.writeString(tmp.resolve("zenwave-templates.yml"), """
                name: ui
                helpers: [ %s ]
                generators:
                  g:
                    templates:
                      - { slot: single, template: a, target: a.txt }
                """.formatted(helpers));
        Files.writeString(tmp.resolve("a.hbs"), template);
        for (int i = 0; i < files.length; i += 2) {
            Files.writeString(tmp.resolve(files[i]), files[i + 1]);
        }
        var set = TemplateSetLoader.forSource(TemplateSetSource.folder(tmp)).section("g").load();
        overrides = set.getHelperOverrides().toString();
        var engine = new HandlebarsEngine();
        set.getTemplates().getTemplateHelpers(null).forEach(engine::registerHelpers);
        var zdl = ZdlModels.parse(MODEL);
        var model = new HashMap<String, Object>(Map.of("zdl", zdl, "service", ZdlModels.service(zdl, "BookingService"),
                "pay", ZdlModels.method(zdl, "BookingService", "payBooking")));
        return engine.processTemplate(model, set.getTemplates().singleTemplates.get(0)).getContent();
    }

    private String overrides;

    @Test
    void fromATemplate() throws IOException {
        assertEquals("""
                action pay HELD, goodNotes, no operation
                pay|Booking| Pay booking, pay booking, URL
                BookingService details false Late:list:false textarea
                code:field:text notes:field:textarea payer:object:""", render("zdl, naming, ui", """
                {{zdl.methodRole pay service zdl}} {{zdl.actionName pay service zdl}} {{#each (zdl.transitionFrom pay)}}{{this}}, {{/each}}\
                {{#each (zdl.typeRules "Booking" zdl)}}{{name}}, {{/each}}{{#if (zdl.operation pay zdl)}}{{else}}no operation{{/if}}
                {{#each (naming.words pay.name)}}{{this}}|{{/each}} {{naming.humanize pay.name}}, {{naming.humanize pay.name "lower"}}, {{naming.capitalize "uRL"}}
                {{#each (ui.services zdl)}}{{name}}{{/each}} {{#with (ui.navigation pay service zdl)}}{{onSuccess.page}} {{onSuccess.written}} \
                {{#each onFailure}}{{error}}:{{page}}:{{redirect}}{{/each}}{{/with}} {{ui.controlKind zdl.entities.Booking.fields.notes}}
                {{#each (ui.formModel "Booking" zdl) as |v k|}}{{#if (eq k "items")}}{{#each v}}{{name}}:{{kind}}:{{control}} {{/each}}{{/if}}{{/each}}""").strip());
    }

    @Test
    void fromJs() throws IOException {
        assertEquals("action|pay|HELD|goodNotes|null|pay,Booking|Pay Booking|Be|1|Booking|Booking|id|details|list|code,notes,payer|card",
                render("zdl, naming, ui, all.js", "{{{all pay service zdl}}}", "all.js", """
                        function all(method, service, zdl) {
                          const z = helpers.zdl, n = helpers.naming, u = helpers.ui;
                          const nav = u.navigation(method, service, zdl), form = u.formModel('Booking', zdl);
                          return [z.methodRole(method, service, zdl), z.actionName(method, service, zdl), z.transitionFrom(method).join(), z.typeRules('Booking', zdl)[0].name,
                            String(z.operation(method, zdl)), n.words(method.name).join(), n.humanize(method.name, 'title'), n.capitalize('be'), u.services(zdl).length,
                            u.aggregate(service, zdl).name, u.serviceName(service), u.key(method, service, zdl)[0].name,
                            nav.onSuccess.page, nav.onFailure[0].page, form.items.map(i => i.name).join(), form.items[2].requiredNames[0]].join('|');
                        }
                        """));
    }

    private static final String FRAMEWORK = """
            function uiLabel(method, service, zdl) { return helpers.naming.humanize(helpers.zdl.actionName(method, service, zdl)); }
            function uiControlKind(field) { return helpers.ui.controlKind(field); }
            function uiPlan(service, zdl) {
              return Object.values(service.methods).map(m => uiLabel(m, service, zdl)).join() + ' ' + uiControlKind(zdl.entities.Booking.fields.notes);
            }
            function controls(zdl) {
              const form = helpers.ui.formModel('Booking', zdl);
              return form.items.map(i => i.control).join() + ' ' + form.items[2].items[0].control;
            }
            """;

    @Test
    void aFunctionOfAFileIsRedefinedInALaterOne() throws IOException {
        assertEquals("List bookings,Get,Pay textarea", render("zdl, naming, ui, framework.js", "{{{uiPlan service zdl}}}", "framework.js", FRAMEWORK));
        assertEquals("List bookings,Get,Put on hold textarea",
                render("zdl, naming, ui, framework.js, mine.js", "{{{uiPlan service zdl}}}", "framework.js", FRAMEWORK, "mine.js", """
                        function uiLabel(method, service, zdl) {
                          return method.name === 'payBooking' ? 'Put on hold' : helpers.naming.humanize(helpers.zdl.actionName(method, service, zdl));
                        }
                        """));
        assertTrue(overrides.contains("mine.js: function 'uiLabel' overrides the one in framework.js"), overrides);
    }

    @Test
    void controlKindIsRedefinedForEverything() throws IOException {
        String mine = """
                const sdk = helpers.ui.controlKind;
                helpers.ui.controlKind = function (field) { return field.type === 'TextBlob' ? 'markdown' : 'my-' + sdk(field); };
                """;
        // from another file, from formModel called in JS and in a template
        assertEquals("List bookings,Get,Pay markdown my-text,markdown, my-text my-text",
                render("zdl, naming, ui, framework.js, mine.js",
                        "{{{uiPlan service zdl}}} {{{controls zdl}}} {{#each (ui.formModel \"Payer\" zdl) as |v k|}}{{#if (eq k \"items\")}}{{#each v}}{{control}}{{/each}}{{/if}}{{/each}}",
                        "framework.js", FRAMEWORK, "mine.js", mine));
        assertTrue(overrides.contains("mine.js: overrides library function ui.controlKind"), overrides);
    }
}
