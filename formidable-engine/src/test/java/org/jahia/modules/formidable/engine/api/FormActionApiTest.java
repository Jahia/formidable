package org.jahia.modules.formidable.engine.api;

import org.jahia.services.content.JCRNodeWrapper;
import org.junit.jupiter.api.Test;

import javax.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** The small value types of the contextual-action SPI. */
class FormActionApiTest {

    @Test
    void aResultIsBuiltFromItsParts() {
        // Verifies the fluent shape and the emptiness test the pipeline relies on.
        assertTrue(FormActionResult.none().isEmpty());
        assertEquals("/a", FormActionResult.redirectTo("/a").redirect().orElseThrow());
        assertEquals("hi", FormActionResult.showMessage("hi").message());
        FormActionResult both = FormActionResult.redirectTo("/a").withMessage("hi");
        assertEquals("/a", both.redirectPath());
        assertEquals("hi", both.message());
        assertEquals("/b", both.withRedirect("/b").redirectPath());
        assertFalse(both.isEmpty());
        assertTrue(FormActionResult.none().redirect().isEmpty());
        FormActionResult toUrl = FormActionResult.showMessage("hi").withRedirectToUrl("https://www.example.com/");
        assertEquals("https://www.example.com/", toUrl.redirectUrl());
        assertEquals("https://www.example.com/", toUrl.redirect().orElseThrow());
        assertEquals("hi", toUrl.message());
        assertNull(toUrl.withRedirect("/a").redirectUrl());
        assertEquals("/a", toUrl.withRedirect("/a").redirectPath());
        // one kind of redirect at a time: the pipeline would otherwise keep the path and drop the URL in silence
        assertThrows(IllegalArgumentException.class, () -> new FormActionResult("/a", "https://www.example.com/", null));
    }

    @Test
    void theContextSnapshotsItsMapsAndReadsTheFirstNonBlankValue() {
        // Verifies the context cannot be changed after the pipeline built it, and the accessors skip blank answers.
        Map<String, List<String>> values = Map.of("email", new ArrayList<>(List.of("", "ada@example.com")));
        FormActionContext context = new FormActionContext(mock(JCRNodeWrapper.class), null, mock(HttpServletRequest.class), null, null,
                Locale.ENGLISH, "mysite", values, Map.of("password", List.of("s3cret")), null);

        assertEquals("ada@example.com", context.parameter("email"));
        assertNull(context.parameter("missing"));
        assertEquals(List.of("s3cret"), context.sensitiveParameters().get("password"));
        assertEquals("s3cret", context.sensitiveParameter("password"));
        assertNull(context.sensitiveParameter("email"));
        assertNull(context.parameter("password"));
        Map<String, List<String>> parameters = context.parameters();
        List<String> noValues = List.of();
        assertThrows(UnsupportedOperationException.class, () -> parameters.put("x", noValues));
        List<String> emails = parameters.get("email");
        assertThrows(UnsupportedOperationException.class, () -> emails.add("y"));
        assertTrue(context.files().isEmpty());
    }

    @Test
    void aMissingFieldNameReadsAsAnUnansweredField() {
        // Verifies parameter(null) answers null, as the parser's map does, where the immutable maps throw: an action
        // reads the name of its field from an action property that may be unset.
        FormActionContext answered = new FormActionContext(mock(JCRNodeWrapper.class), null, mock(HttpServletRequest.class), null, null,
                Locale.ENGLISH, "mysite", Map.of("email", List.of("ada@example.com")), null, null);
        FormActionContext empty = new FormActionContext(mock(JCRNodeWrapper.class), null, mock(HttpServletRequest.class), null, null,
                Locale.ENGLISH, "mysite", null, null, null);

        assertNull(answered.parameter(null));
        assertNull(empty.parameter(null));
        assertNull(answered.sensitiveParameter(null));
        assertNull(empty.sensitiveParameter("password"));
    }

    @Test
    void theLegacyMethodOfAContextualActionIsNeverUsable() {
        // Verifies a contextual action fails loudly if some caller treats it as a plain action.
        ContextualFormAction action = new ContextualFormAction() {
            @Override public String getNodeType() { return "t:x"; }
            @Override public FormActionResult execute(FormActionContext context) { return FormActionResult.none(); }
        };
        Map<String, List<String>> noParameters = Map.of();
        List<SubmittedFile> noFiles = List.of();
        assertThrows(UnsupportedOperationException.class, () -> action.execute(null, null, null, noParameters, noFiles));
    }

    @Test
    void neitherAFormActionNorAFieldActionReceivesASensitiveValueUnlessItOptsIn() {
        // Verifies the defaults of the three opt-ins: a contextual action selects no sensitive field, a field action
        // does not judge one, and a field-action types service that does not answer leaves every type out.
        ContextualFormAction action = new ContextualFormAction() {
            @Override public String getNodeType() { return "t:x"; }
            @Override public FormActionResult execute(FormActionContext context) { return FormActionResult.none(); }
        };
        FieldAction check = new FieldAction() {
            @Override public String getNodeType() { return "t:check"; }
            @Override public FieldActionResult execute(JCRNodeWrapper actionNode, FieldActionRequest request) { return FieldActionResult.accept(); }
        };

        FieldActionTypes types = actionList -> List.of();

        assertSame(SensitiveFields.none(), action.sensitiveFieldsConsumed(mock(JCRNodeWrapper.class)));
        assertFalse(check.consumesSensitiveValues());
        assertFalse(types.consumesSensitiveValues("myco:passwordPolicyAction"));
    }

    @Test
    void aFieldActionRequestNeverPrintsItsValue() {
        // Verifies the log hygiene of what a field action judges: a log line that prints the request names the form,
        // the field and the locale, never the value, which may be a password.
        FieldActionRequest request = new FieldActionRequest("8f7e2a10-0000-4000-8000-000000000001", "password",
                "S3cretPass!", Locale.FRENCH);

        String printed = request.toString();

        assertFalse(printed.contains("S3cretPass!"), printed);
        assertTrue(printed.contains("8f7e2a10-0000-4000-8000-000000000001"), printed);
        assertTrue(printed.contains("password"), printed);
        assertTrue(printed.contains("fr"), printed);
    }

    @Test
    void aRefusalCarriesWhatTheVisitorReads() {
        // Verifies the refusal factories: the status, the log message, the visitor's text and the field messages, kept
        // apart; an opaque failure tells the visitor nothing.
        FormActionException banner = FormActionException.refusal(429, "rate limit", "Too many attempts.");
        FormActionException withFields = FormActionException.refusal(422, "CRM", "Check the fields below.",
                List.of(VisitorFieldMessage.error("vat", "Invalid VAT."), VisitorFieldMessage.warning("phone", "Use +33.")));

        assertEquals(429, banner.getHttpStatus());
        assertEquals("rate limit", banner.getMessage());
        assertEquals("Too many attempts.", banner.getVisitorMessage());
        assertTrue(banner.getFieldMessages().isEmpty());
        assertEquals(VisitorFieldMessage.Level.WARNING, withFields.getFieldMessages().get(1).level());
        assertNull(FormActionException.serverError("boom").getVisitorMessage());
        assertTrue(FormActionException.serverError("boom").getFieldMessages().isEmpty());
    }

    @Test
    void aRefusalAlwaysTellsTheVisitorWhy() {
        // Verifies the text above the form is mandatory, the status is an error status, and a field message names its
        // field and has a text.
        assertThrows(IllegalArgumentException.class, () -> FormActionException.refusal(422, "x", " "));
        for (int status : new int[]{200, 302, 399, 600}) {
            assertThrows(IllegalArgumentException.class, () -> FormActionException.refusal(status, "x", "Try later."),
                    String.valueOf(status));
        }
        for (int status : new int[]{400, 599}) {
            assertEquals(status, FormActionException.refusal(status, "x", "Try later.").getHttpStatus());
        }
        List<VisitorFieldMessage> fieldMessages = List.of(VisitorFieldMessage.error("vat", "Invalid."));
        assertThrows(IllegalArgumentException.class, () -> FormActionException.refusal(422, "x", null, fieldMessages));
        assertThrows(IllegalArgumentException.class, () -> VisitorFieldMessage.error(" ", "Invalid."));
        assertThrows(IllegalArgumentException.class, () -> VisitorFieldMessage.warning("vat", ""));
    }

    @Test
    void aSubclassThatDeclaresTheGetterIsARefusal() {
        // Verifies a module's own subclass, written before the refusal API, overrides the getter the pipeline reads
        // (the pipeline test answers FMDB-018 for it).
        FormActionException legacy = new FormActionException("Sign-in failed", 401) {
            @Override public String getVisitorMessage() { return "Wrong e-mail or password."; }
        };

        assertEquals("Wrong e-mail or password.", legacy.getVisitorMessage());
        assertTrue(legacy.getFieldMessages().isEmpty());
    }

    @Test
    void anExceptionBuiltWithoutACauseStillTakesOneLater() {
        // Verifies the constructors without a cause leave it unset, as Throwable(String) does: an action that builds
        // the exception first and attaches the cause later keeps working.
        IllegalStateException cause = new IllegalStateException("crm down");
        for (FormActionException e : List.of(FormActionException.serverError("x"), FormActionException.badRequest("x"),
                new FormActionException("x", 502), FormActionException.refusal(422, "x", "Réessayez plus tard"))) {
            assertSame(e, e.initCause(cause));
            assertSame(cause, e.getCause());
        }
    }
}
