package org.jahia.modules.formidable.engine.servlet;

import org.jahia.modules.formidable.engine.actions.field.FieldActionMessage;
import org.jahia.modules.formidable.engine.api.AcceptedSubmission;
import org.jahia.modules.formidable.engine.api.FormAction;
import org.jahia.modules.formidable.engine.api.FormActionException;
import org.jahia.modules.formidable.engine.api.FormActionResult;
import org.jahia.modules.formidable.engine.config.captcha.CaptchaConfigService;
import org.jahia.modules.formidable.engine.config.fieldactions.FieldActionsConfigService;
import org.jahia.modules.formidable.engine.config.uploads.UploadsConfigService;
import org.jahia.modules.formidable.engine.options.FormidableOptionsSourceService;
import org.jahia.services.content.JCRNodeWrapper;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** What the response carries of a contextual action: {@code redirect}, {@code userMessage}, and the keys no enricher may take. */
class FormSubmitServletBrowserInstructionTest {

    private static FormSubmitServlet servlet(SubmissionException rejection, FormActionResult instruction) {
        FormSubmitServlet servlet = new FormSubmitServlet() {
            @Override
            boolean isRequestAllowed() {
                return true;
            }

            @Override
            FormSubmissionPipeline createPipeline() {
                return new FormSubmissionPipeline(new FormSubmissionPipeline.Themes(mock(UploadsConfigService.class), mock(CaptchaConfigService.class), mock(FieldActionsConfigService.class)), List.<FormAction>of(),
                        mock(FormidableOptionsSourceService.class), () -> false) {
                    @Override
                    void run(HttpServletRequest req) throws SubmissionException {
                        if (rejection != null) {
                            throw rejection;
                        }
                    }

                    @Override
                    AcceptedSubmission accepted() {
                        return new AcceptedSubmission(mock(JCRNodeWrapper.class), "mysite", Locale.ENGLISH, Map.of());
                    }

                    @Override
                    FormActionResult browserInstruction() {
                        return instruction;
                    }
                };
            }
        };
        servlet.setUploadsConfig(mock(UploadsConfigService.class));
        servlet.setCaptchaConfig(mock(CaptchaConfigService.class));
        servlet.setFieldActionsConfig(mock(FieldActionsConfigService.class));
        return servlet;
    }

    private record Answer(int status, JSONObject body) {
    }

    private static Answer post(FormSubmitServlet servlet) throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);
        StringWriter out = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(out));
        servlet.doPost(mock(HttpServletRequest.class), response);
        ArgumentCaptor<Integer> status = ArgumentCaptor.forClass(Integer.class);
        verify(response, atLeastOnce()).setStatus(status.capture());
        return new Answer(status.getValue(), new JSONObject(out.toString()));
    }

    @Test
    void anAcceptedSubmissionCarriesTheRedirectAndTheEscapedMessage() throws Exception {
        // Verifies the success body: the redirect as the pipeline validated it, and the action's plain message escaped
        // here, since the browser renders userMessage as HTML like every other message of the island.
        Answer answer = post(servlet(null, new FormActionResult("/sites/mysite/account.html", null, "Bienvenue <b>Ada</b> & merci")));

        assertEquals(200, answer.status());
        assertTrue(answer.body().getBoolean("success"));
        assertEquals("/sites/mysite/account.html", answer.body().getString("redirect"));
        assertEquals("Bienvenue &lt;b&gt;Ada&lt;/b&gt; &amp; merci", answer.body().getString("userMessage"));
    }

    @Test
    void aRedirectToAUrlTravelsInTheSameKey() throws Exception {
        // Verifies the two kinds of redirect share the one key the island reads.
        Answer answer = post(servlet(null, FormActionResult.redirectToUrl("https://www.example.com/merci")));

        assertEquals("https://www.example.com/merci", answer.body().getString("redirect"));
    }

    @Test
    void anActionThatSaidNothingAddsNothing() throws Exception {
        // Verifies backward compatibility: no instruction, a body identical to the one before the SPI existed.
        Answer answer = post(servlet(null, FormActionResult.none()));

        assertEquals(200, answer.status());
        assertFalse(answer.body().has("redirect"));
        assertFalse(answer.body().has("userMessage"));
    }

    @Test
    void anEnricherCannotTakeRedirectNorUserMessage() throws Exception {
        // Verifies the reservation: a response enricher (a third-party module) must not be able to send the visitor
        // elsewhere, nor to put its own text where the action's belongs.
        FormSubmitServlet servlet = servlet(null, FormActionResult.none());
        servlet.bindResponseEnricher(submission -> Map.of("redirect", "https://evil.example", "userMessage", "pwned", "mine", "kept"));

        Answer answer = post(servlet);

        assertFalse(answer.body().has("redirect"));
        assertFalse(answer.body().has("userMessage"));
        assertEquals("kept", answer.body().getString("mine"));
    }

    @Test
    void aRejectionCarriesNeitherKey() throws Exception {
        // Verifies the instruction belongs to an accepted submission only: a rejected one keeps the visitor on the form.
        Answer answer = post(servlet(new SubmissionException(ErrorCode.FMDB_010, "bad format"),
                new FormActionResult("/sites/mysite/account.html", null, "Bienvenue")));

        assertFalse(answer.body().getBoolean("success"));
        assertFalse(answer.body().has("redirect"));
        assertFalse(answer.body().has("userMessage"));
    }

    @Test
    void aRefusalCarriesTheVisitorsTextAndTheFieldMessagesButNoRedirect() throws Exception {
        // Verifies FMDB-018: the action's status, the code, its text escaped in userMessage, the anchored messages and
        // the progress; the redirect an earlier action asked for is not sent, the visitor stays on the form.
        SubmissionException refusal = new SubmissionException("CRM rejected the record", 1, 2, null, 429,
                "Trop de <tentatives> & d'erreurs",
                List.of(new FieldActionMessage(FieldActionMessage.Level.ERROR, "TVA invalide", "vat", null, "t:crm")));

        Answer answer = post(servlet(refusal, new FormActionResult("/sites/mysite/account.html", null, null)));

        assertEquals(429, answer.status());
        assertFalse(answer.body().getBoolean("success"));
        assertEquals("FMDB-018", answer.body().getString("errorCode"));
        assertEquals("Trop de &lt;tentatives&gt; &amp; d'erreurs", answer.body().getString("userMessage"));
        assertEquals("vat", answer.body().getJSONArray("messages").getJSONObject(0).getString("field"));
        assertFalse(answer.body().getJSONArray("messages").getJSONObject(0).has("actionType"));
        assertEquals(1, answer.body().getInt("actionsCompleted"));
        assertFalse(answer.body().has("redirect"));
    }

    @Test
    void theReservedKeysIncludeTheTwoNewOnes() {
        assertTrue(FormSubmitServlet.RESERVED_KEYS.containsAll(java.util.Set.of("redirect", "userMessage")));
    }

    /** What the servlet logs while it answers the rejection: the test backend writes to System.err. */
    private static String logOf(SubmissionException rejection) throws Exception {
        PrintStream previous = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            post(servlet(rejection, null));
        } finally {
            System.setErr(previous);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    private static SubmissionException failedAction(ErrorCode code, FormActionException failure) {
        String internalMessage = "Action 't:crm' failed (0/1 actions completed): " + failure.getMessage();
        return code == ErrorCode.FMDB_018
                ? new SubmissionException(internalMessage, 0, 1, failure, failure.getHttpStatus(),
                        failure.getVisitorMessage(), List.of())
                : new SubmissionException(code, internalMessage, 0, 1, failure, failure.getHttpStatus());
    }

    @Test
    void theCauseAnActionHandsOverReachesTheLogWhateverTheStatus() throws Exception {
        // Verifies a refusal at 422 keeps the cause its action handed over for diagnosis, as refusal(..., cause) promises.
        String log = logOf(failedAction(ErrorCode.FMDB_018,
                FormActionException.refusal(422, "CRM rejected the record", "Vérifiez vos données", List.of(), new IOException("crm timeout"))));

        assertTrue(log.contains("Rejected [FMDB-018]"), log);
        assertTrue(log.contains("java.io.IOException: crm timeout"), log);
    }

    @Test
    void anOpaqueActionFailureWithAWrappedCauseKeepsItsStackToo() throws Exception {
        // Verifies the same rule for an opaque failure (FMDB-008) under 500: a cause with a cause of its own is logged.
        String log = logOf(failedAction(ErrorCode.FMDB_008,
                new FormActionException("CRM unreachable", 422, new IllegalStateException("pool", new IOException("crm down")))));

        assertTrue(log.contains("Rejected [FMDB-008]"), log);
        assertTrue(log.contains("java.io.IOException: crm down"), log);
    }

    @Test
    void anActionFailureWithoutACauseLogsOneLine() throws Exception {
        // Verifies the stack stays out of the log of an expected refusal: a 4xx failure without a cause is one line.
        String log = logOf(failedAction(ErrorCode.FMDB_018,
                FormActionException.refusal(401, "Sign-in refused", "Adresse ou mot de passe incorrect")));

        assertTrue(log.contains("Rejected [FMDB-018]"), log);
        assertFalse(log.contains("\tat "), log);
    }
}
