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
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Two files of the e-mail content action whose attachment names match are both attached: the second one gets a
 * numbered name, which is never the name of another file of the submission.
 */
class SendEmailContentAttachmentNamesTest {

    private static final String ACTION_PATH = "/sites/study/home/form/actions/mail";
    private static final String PDF = "application/pdf";
    private static final int SERVER_LIMIT_BYTES = 1024;

    @Test
    void twoNamesThatDifferOnlyByAccentsAreBothAttached() throws Exception {
        // the attachment name is the ASCII fallback, which turns each accented letter into '_'
        MailMessage sent = send(Locale.ENGLISH,
                new SubmittedFile("first", "relevé.pdf", PDF, new byte[] {1}),
                new SubmittedFile("second", "relevè.pdf", PDF, new byte[] {2}));

        Map<String, DataHandler> attached = sent.getAttachments();
        assertEquals(List.of("relev_.pdf", "relev_ (2).pdf"), List.copyOf(attached.keySet()));
        assertContent(new byte[] {1}, attached.get("relev_.pdf"));
        assertContent(new byte[] {2}, attached.get("relev_ (2).pdf"));
        assertEquals("relev_ (2).pdf", attached.get("relev_ (2).pdf").getName());
    }

    @Test
    void identicalNamesFromTwoFieldsAreAllAttachedInTheirOrder() throws Exception {
        MailMessage sent = send(Locale.ENGLISH,
                new SubmittedFile("front", "scan.pdf", PDF, new byte[] {1}),
                new SubmittedFile("back", "scan.pdf", PDF, new byte[] {2}),
                new SubmittedFile("other", "SCAN.pdf", PDF, new byte[] {3}),
                new SubmittedFile("notes", "notes", PDF, new byte[] {4}),
                new SubmittedFile("more", "notes", PDF, new byte[] {5}));

        Map<String, DataHandler> attached = sent.getAttachments();
        assertEquals(List.of("scan.pdf", "scan (2).pdf", "SCAN (3).pdf", "notes", "notes (2)"), List.copyOf(attached.keySet()));
        assertContent(new byte[] {2}, attached.get("scan (2).pdf"));
        assertContent(new byte[] {3}, attached.get("SCAN (3).pdf"));
        assertFalse(sent.getTextBody().contains("The file"), sent.getTextBody());
    }

    @Test
    void aNumberedNameNeverTakesTheNameOfALaterFile() throws Exception {
        MailMessage sent = send(Locale.ENGLISH,
                new SubmittedFile("first", "a.pdf", PDF, new byte[] {1}),
                new SubmittedFile("second", "a.pdf", PDF, new byte[] {2}),
                new SubmittedFile("third", "a (2).pdf", PDF, new byte[] {3}));

        Map<String, DataHandler> attached = sent.getAttachments();
        assertEquals(List.of("a.pdf", "a (3).pdf", "a (2).pdf"), List.copyOf(attached.keySet()));
        assertContent(new byte[] {2}, attached.get("a (3).pdf"));
        assertContent(new byte[] {3}, attached.get("a (2).pdf"));
    }

    @Test
    void aNumberedNameSkipsEveryNameTakenAndKeepsALeadingDot() {
        assertEquals(List.of("a.pdf", "a (2).pdf", "A (4).PDF", "a (3).pdf", ".hidden", ".hidden (2)"),
                SendEmailContentFormAction.uniqueNames(List.of("a.pdf", "a (2).pdf", "A.PDF", "a (3).pdf", ".hidden", ".hidden")));
    }

    @Test
    void aFileOverTheLimitIsNamedInTheBodyWhileTheDuplicatesAreAllAttached() throws Exception {
        String bigName = "<big>.pdf";
        MailMessage sent = send(Locale.ENGLISH,
                new SubmittedFile("front", "scan.pdf", PDF, new byte[] {1}),
                new SubmittedFile("big", bigName, PDF, new byte[SERVER_LIMIT_BYTES + 1]),
                new SubmittedFile("back", "scan.pdf", PDF, new byte[] {2}));

        assertEquals(List.of("scan.pdf", "scan (2).pdf"), List.copyOf(sent.getAttachments().keySet()));
        assertTrue(sent.getTextBody().endsWith(
                "\n\nThe file \"" + bigName + "\" was not attached to this e-mail because of its size.\n"), sent.getTextBody());
        assertTrue(sent.getHtmlBody().contains(
                "</table><p>The file &quot;&lt;big&gt;.pdf&quot; was not attached to this e-mail because of its size.</p></body>"),
                sent.getHtmlBody());
    }

    private static void assertContent(byte[] expected, DataHandler handler) throws Exception {
        assertArrayEquals(expected, handler.getInputStream().readAllBytes());
    }

    private static MailMessage send(Locale locale, SubmittedFile... files) throws Exception {
        MailService mailService = mock(MailService.class);
        when(mailService.isEnabled()).thenReturn(true);
        UploadsConfigService config = mock(UploadsConfigService.class);
        when(config.getUploadMaxFileSizeBytes()).thenReturn((long) SERVER_LIMIT_BYTES);
        JCRSessionWrapper session = mock(JCRSessionWrapper.class);
        when(session.getLocale()).thenReturn(locale);

        SendEmailContentFormAction action = new SendEmailContentFormAction();
        action.bindMailService(mailService);
        action.setConfigService(config);

        action.execute(actionNode(), null, session, Map.of("name", List.of("Ada")), List.of(files));

        ArgumentCaptor<MailMessage> sent = ArgumentCaptor.forClass(MailMessage.class);
        verify(mailService).sendMessage(sent.capture());
        return sent.getValue();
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
