package org.jahia.modules.formidable.engine.actions.form.email;

import org.jahia.modules.formidable.engine.api.SubmittedFile;
import org.jahia.modules.formidable.engine.config.uploads.UploadsConfigService;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.mail.MailMessage;
import org.jahia.services.mail.MailService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.activation.DataHandler;
import javax.mail.util.ByteArrayDataSource;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Every file of the e-mail content action reaches the e-mail or its body: two files whose attachment names match are
 * both attached, and a file that cannot be attached is named in the body and logged.
 */
class SendEmailContentAttachmentNamesTest {

    private static final String ACTION_PATH = "/sites/study/home/form/actions/mail";
    private static final String PDF = "application/pdf";
    private static final String CONTENT_MARKER = "SECRET-CONTENT";
    private static final String READ_FAILURE = "READ-FAILURE-DETAIL";
    private static final String BROKEN = "broken.pdf";

    @Test
    void twoNamesThatDifferOnlyByAccentsAreBothAttached() throws Exception {
        // the attachment name is the ASCII fallback, which turns each accented letter into '_'
        Sent sent = send(Locale.ENGLISH,
                new SubmittedFile("first", "relevé.pdf", PDF, new byte[] {1}),
                new SubmittedFile("second", "relevè.pdf", PDF, new byte[] {2}));

        Map<String, DataHandler> attached = sent.message().getAttachments();
        assertEquals(List.of("relev_.pdf", "relev_ (2).pdf"), List.copyOf(attached.keySet()));
        assertContent(new byte[] {1}, attached.get("relev_.pdf"));
        assertContent(new byte[] {2}, attached.get("relev_ (2).pdf"));
        assertEquals("relev_ (2).pdf", attached.get("relev_ (2).pdf").getName());
    }

    @Test
    void identicalNamesFromTwoFieldsAreAllAttachedInTheirOrder() throws Exception {
        Sent sent = send(Locale.ENGLISH,
                new SubmittedFile("front", "scan.pdf", PDF, new byte[] {1}),
                new SubmittedFile("back", "scan.pdf", PDF, new byte[] {2}),
                new SubmittedFile("other", "SCAN.pdf", PDF, new byte[] {3}),
                new SubmittedFile("notes", "notes", PDF, new byte[] {4}),
                new SubmittedFile("more", "notes", PDF, new byte[] {5}));

        Map<String, DataHandler> attached = sent.message().getAttachments();
        assertEquals(List.of("scan.pdf", "scan (2).pdf", "SCAN (3).pdf", "notes", "notes (2)"), List.copyOf(attached.keySet()));
        assertContent(new byte[] {2}, attached.get("scan (2).pdf"));
        assertContent(new byte[] {3}, attached.get("SCAN (3).pdf"));
        assertFalse(sent.message().getTextBody().contains("The file"), sent.message().getTextBody());
    }

    @Test
    void aNumberedNameNeverTakesTheNameOfALaterFile() {
        Set<String> used = new HashSet<>();

        assertEquals("a.pdf", SendEmailContentFormAction.uniqueName("a.pdf", used));
        assertEquals("a (2).pdf", SendEmailContentFormAction.uniqueName("a.pdf", used));
        assertEquals("a (2) (2).pdf", SendEmailContentFormAction.uniqueName("a (2).pdf", used));
        assertEquals(".hidden", SendEmailContentFormAction.uniqueName(".hidden", used));
        assertEquals(".hidden (2)", SendEmailContentFormAction.uniqueName(".hidden", used));
    }

    @Test
    void aFileThatCannotBeAttachedIsNamedInTheBodyAndLogged() throws Exception {
        Sent sent = send(Locale.ENGLISH, new SubmittedFile("cv", "cv.pdf", PDF, new byte[] {1}),
                new SubmittedFile("proof", BROKEN, PDF, CONTENT_MARKER.getBytes(StandardCharsets.UTF_8)));

        assertEquals(List.of("cv.pdf"), List.copyOf(sent.message().getAttachments().keySet()));
        assertTrue(sent.message().getTextBody().endsWith(
                "\n\nThe file \"broken.pdf\" could not be attached to this e-mail.\n"), sent.message().getTextBody());
        assertTrue(sent.message().getHtmlBody().contains(
                "</table><p>The file &quot;broken.pdf&quot; could not be attached to this e-mail.</p></body>"),
                sent.message().getHtmlBody());
        assertTrue(sent.log().contains("WARN") && sent.log().contains("File of field 'proof' left out of the e-mail of "
                + ACTION_PATH + ": it could not be attached (IllegalStateException)."), sent.log());
        assertFalse(sent.log().contains(CONTENT_MARKER), "the log never holds the content of the file");
        assertFalse(sent.log().contains(READ_FAILURE), "the log never holds the detail of the failure");
    }

    @Test
    void theLineOfAFileThatCannotBeAttachedIsInTheLanguageOfTheSubmission() throws Exception {
        Sent sent = send(Locale.FRENCH, new SubmittedFile("proof", BROKEN, PDF, new byte[] {1}));

        assertTrue(sent.message().getTextBody().contains(
                "Le fichier « broken.pdf » n'a pas pu être joint à cet email."),
                sent.message().getTextBody());
    }

    private record Sent(MailMessage message, String log) {
    }

    private static void assertContent(byte[] expected, DataHandler handler) throws Exception {
        assertArrayEquals(expected, handler.getInputStream().readAllBytes());
    }

    private static Sent send(Locale locale, SubmittedFile... files) throws Exception {
        MailService mailService = mock(MailService.class);
        when(mailService.isEnabled()).thenReturn(true);
        UploadsConfigService config = mock(UploadsConfigService.class);
        when(config.getUploadMaxFileSizeBytes()).thenReturn(1024L);
        JCRSessionWrapper session = mock(JCRSessionWrapper.class);
        when(session.getLocale()).thenReturn(locale);

        // the file named BROKEN cannot be read, as when its bytes are gone
        SendEmailContentFormAction action = new SendEmailContentFormAction() {
            @Override
            ByteArrayDataSource readFile(SubmittedFile file) {
                if (BROKEN.equals(file.originalName())) {
                    throw new IllegalStateException(READ_FAILURE);
                }
                return super.readFile(file);
            }
        };
        action.bindMailService(mailService);
        action.setConfigService(config);

        PrintStream previous = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            action.execute(actionNode(), null, session, Map.of("name", List.of("Ada")), List.of(files));
        } finally {
            System.setErr(previous);
        }

        ArgumentCaptor<MailMessage> sent = ArgumentCaptor.forClass(MailMessage.class);
        verify(mailService).sendMessage(sent.capture());
        return new Sent(sent.getValue(), captured.toString(StandardCharsets.UTF_8));
    }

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
