package org.jahia.modules.formidable.engine.actions.form.email;

import org.jahia.modules.formidable.engine.api.SubmittedFile;
import org.jahia.modules.formidable.engine.config.uploads.UploadsConfigService;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.mail.MailMessage;
import org.jahia.services.mail.MailService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;

import javax.jcr.RepositoryException;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A file over the attachment limit of the e-mail content action is left out: a WARN line names its field, its size and
 * the limit, and the body of the e-mail names the file in the submission's language.
 */
class SendEmailContentAttachmentLimitTest {

    private static final String ACTION_PATH = "/sites/study/home/form/actions/mail";
    private static final long SERVER_LIMIT_BYTES = 8;
    private static final String CONTENT_MARKER = "SECRET-CONTENT";
    private static final String PDF = "application/pdf";
    private static final String FIELD = "cv";
    private static final String CV = "cv.pdf";
    private static final String BIG = "big.pdf";
    private static final String NOT_ATTACHED = "was not attached";
    private static final String WARN = "WARN";
    private static final String BIG_IN_ENGLISH = "The file \"big.pdf\" was not attached to this e-mail because of its size.";
    private static final String BIG_IN_FRENCH = "Le fichier \u00ab\u00a0big.pdf\u00a0\u00bb n'a pas \u00e9t\u00e9 joint \u00e0 cet email en raison de sa taille.";

    @Test
    void aFileUnderTheLimitIsAttachedAndTheBodySaysNothing() throws Exception {
        Sent sent = send(Locale.ENGLISH, new SubmittedFile(FIELD, CV, PDF, new byte[] {1, 2, 3}));

        assertEquals(List.of(CV), List.copyOf(sent.message().getAttachments().keySet()));
        assertFalse(sent.message().getTextBody().contains(NOT_ATTACHED), sent.message().getTextBody());
        assertFalse(sent.message().getHtmlBody().contains(NOT_ATTACHED), sent.message().getHtmlBody());
        assertFalse(sent.log().contains(WARN), sent.log());
    }

    @Test
    void aFileOverTheLimitIsLeftOutLoggedAndNamedInTheBody() throws Exception {
        byte[] content = (CONTENT_MARKER + "-over-the-limit").getBytes(StandardCharsets.UTF_8);
        Sent sent = send(Locale.ENGLISH,
                new SubmittedFile(FIELD, CV, PDF, new byte[] {1}),
                new SubmittedFile("portfolio", "portfolio.pdf", PDF, content));

        assertEquals(List.of(CV), List.copyOf(sent.message().getAttachments().keySet()));
        assertTrue(sent.log().contains(WARN), sent.log());
        assertTrue(sent.log().contains("File of field 'portfolio' left out of the e-mail of " + ACTION_PATH + ": "
                + content.length + " bytes, over the attachment limit of " + SERVER_LIMIT_BYTES + " bytes."), sent.log());
        assertFalse(sent.log().contains(CONTENT_MARKER), "the log never holds the content of the file");
        assertTrue(sent.message().getTextBody().endsWith(
                "\n\nThe file \"portfolio.pdf\" " + NOT_ATTACHED + " to this e-mail because of its size.\n"), sent.message().getTextBody());
        assertTrue(sent.message().getHtmlBody().contains(
                "</table><p>The file &quot;portfolio.pdf&quot; was not attached to this e-mail because of its size.</p></body>"),
                sent.message().getHtmlBody());
        assertFalse(sent.message().getHtmlBody().contains("href"), "the body gives no link to the file");
    }

    @Test
    void theFileNameIsEscapedInTheHtmlBodyAndKeptAsSentInTheTextBody() throws Exception {
        String name = "<img src=x onerror=alert(1)>&${name}.pdf";
        Sent sent = send(Locale.ENGLISH, new SubmittedFile(FIELD, name, PDF, new byte[16]));

        String html = sent.message().getHtmlBody();
        assertTrue(html.contains("The file &quot;&lt;img src=x onerror=alert(1)&gt;&amp;${name}.pdf&quot; was not attached"), html);
        assertFalse(html.contains("<img"), html);
        assertTrue(sent.message().getTextBody().contains("The file \"" + name + "\" " + NOT_ATTACHED), sent.message().getTextBody());
    }

    @Test
    void theLineIsInTheLanguageOfTheSubmission() throws Exception {
        Map<Locale, String> expected = new LinkedHashMap<>();
        expected.put(Locale.ENGLISH, BIG_IN_ENGLISH);
        expected.put(Locale.FRENCH, BIG_IN_FRENCH);
        expected.put(Locale.GERMAN, "Die Datei \u201ebig.pdf\u201c wurde wegen ihrer Gr\u00f6\u00dfe nicht an diese E-Mail angeh\u00e4ngt.");
        expected.put(Locale.forLanguageTag("es"), "El archivo \u00abbig.pdf\u00bb no se adjunt\u00f3 a este correo debido a su tama\u00f1o.");
        // a language with no bundle of its own reads the base one, never the server's own language
        expected.put(Locale.ITALIAN, BIG_IN_ENGLISH);

        List<Executable> checks = new ArrayList<>();
        for (Map.Entry<Locale, String> entry : expected.entrySet()) {
            Sent sent = send(entry.getKey(), new SubmittedFile(FIELD, BIG, PDF, new byte[16]));
            checks.add(() -> assertTrue(sent.message().getTextBody().contains(entry.getValue()),
                    entry.getKey() + ": " + sent.message().getTextBody()));
        }
        assertAll(checks);
    }

    @Test
    void afterReleaseTheLineIsInTheLanguageOfTheActionSession() throws Exception {
        // after release the engine hands no visitor session, and opens the action's session in the submission's language
        Sent sent = sendWith(null, Locale.FRENCH, new SubmittedFile(FIELD, BIG, PDF, new byte[16]));

        assertTrue(sent.message().getTextBody().contains(BIG_IN_FRENCH), sent.message().getTextBody());
    }

    @Test
    void noLanguageAtAllGivesTheEnglishLineAndNeverTheServerLanguage() throws Exception {
        Locale serverLocale = Locale.getDefault();
        Locale.setDefault(Locale.FRENCH);
        try {
            Sent sent = sendWith(null, null, new SubmittedFile(FIELD, BIG, PDF, new byte[16]));

            assertTrue(sent.message().getTextBody().contains(BIG_IN_ENGLISH), sent.message().getTextBody());
        } finally {
            Locale.setDefault(serverLocale);
        }
    }

    @Test
    void anActionSessionThatCannotBeReadGivesTheEnglishLineAndAWarning() throws Exception {
        Sent sent = sendWithActionSession(null, actionNode -> when(actionNode.getSession()).thenThrow(new RepositoryException("closed")),
                new SubmittedFile(FIELD, BIG, PDF, new byte[16]));

        assertTrue(sent.message().getTextBody().contains(BIG_IN_ENGLISH), sent.message().getTextBody());
        assertTrue(sent.log().contains("WARN") && sent.log().contains("Could not read the language of the session of action node '"
                + ACTION_PATH + "'"), sent.log());
    }

    @Test
    void anActionSessionThatCannotBeReadWarnsNothingWhenNoFileIsLeftOut() throws Exception {
        Sent sent = sendWithActionSession(null, actionNode -> when(actionNode.getSession()).thenThrow(new RepositoryException("closed")),
                new SubmittedFile(FIELD, CV, PDF, new byte[] {1}));

        assertFalse(sent.log().contains(WARN), sent.log());
    }

    @Test
    void aLeftOutFileWithNoNameStillSendsTheEmail() throws Exception {
        Sent sent = send(Locale.ENGLISH, new SubmittedFile(FIELD, null, PDF, new byte[16]));

        assertTrue(sent.message().getTextBody().contains("The file \"\" " + NOT_ATTACHED), sent.message().getTextBody());
    }

    private record Sent(MailMessage message, String log) {
    }

    /** How a test stubs the session of the action node. */
    @FunctionalInterface
    private interface ActionSessionStub {
        void stub(JCRNodeWrapper actionNode) throws Exception;
    }

    private static Sent send(Locale locale, SubmittedFile... files) throws Exception {
        return sendWith(locale, Locale.ENGLISH, files);
    }

    /**
     * Runs the action with the visitor's session in {@code visitorLocale}, or with no visitor session when it is null, as
     * after release; the action node's own session is in {@code actionLocale}.
     */
    private static Sent sendWith(Locale visitorLocale, Locale actionLocale, SubmittedFile... files) throws Exception {
        JCRSessionWrapper actionSession = mock(JCRSessionWrapper.class);
        when(actionSession.getLocale()).thenReturn(actionLocale);
        return sendWithActionSession(visitorLocale, actionNode -> when(actionNode.getSession()).thenReturn(actionSession), files);
    }

    private static Sent sendWithActionSession(Locale visitorLocale, ActionSessionStub actionSession, SubmittedFile... files)
            throws Exception {
        MailService mailService = mock(MailService.class);
        when(mailService.isEnabled()).thenReturn(true);
        UploadsConfigService config = mock(UploadsConfigService.class);
        when(config.getUploadMaxFileSizeBytes()).thenReturn(SERVER_LIMIT_BYTES);
        JCRSessionWrapper session = null;
        if (visitorLocale != null) {
            session = mock(JCRSessionWrapper.class);
            when(session.getLocale()).thenReturn(visitorLocale);
        }
        JCRNodeWrapper actionNode = actionNode();
        actionSession.stub(actionNode);

        SendEmailContentFormAction action = new SendEmailContentFormAction();
        action.bindMailService(mailService);
        action.setConfigService(config);

        PrintStream previous = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            action.execute(actionNode, null, session, Map.of("name", List.of("Ada")), List.of(files));
        } finally {
            System.setErr(previous);
        }

        ArgumentCaptor<MailMessage> sent = ArgumentCaptor.forClass(MailMessage.class);
        verify(mailService).sendMessage(sent.capture());
        return new Sent(sent.getValue(), captured.toString(StandardCharsets.UTF_8));
    }

    /** An action with files attached, and no limit of its own: the server limit of the test applies. */
    private static JCRNodeWrapper actionNode() throws Exception {
        JCRNodeWrapper actionNode = mock(JCRNodeWrapper.class);
        when(actionNode.getPath()).thenReturn(ACTION_PATH);
        JCRPropertyWrapper to = mock(JCRPropertyWrapper.class);
        when(to.getString()).thenReturn("team@example.com");
        when(actionNode.hasProperty("to")).thenReturn(true);
        when(actionNode.getProperty("to")).thenReturn(to);
        JCRPropertyWrapper attachFiles = mock(JCRPropertyWrapper.class);
        when(attachFiles.getBoolean()).thenReturn(true);
        when(actionNode.hasProperty("attachFiles")).thenReturn(true);
        when(actionNode.getProperty("attachFiles")).thenReturn(attachFiles);
        return actionNode;
    }
}
