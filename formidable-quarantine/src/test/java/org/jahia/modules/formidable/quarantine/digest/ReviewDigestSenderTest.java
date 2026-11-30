package org.jahia.modules.formidable.quarantine.digest;

import org.jahia.modules.formidable.quarantine.Configs;
import org.jahia.modules.formidable.quarantine.api.RunReport;
import org.jahia.modules.formidable.quarantine.store.CheckStore;
import org.jahia.modules.formidable.quarantine.store.DecisionRecord;
import org.jahia.modules.formidable.quarantine.store.HeldRecord;
import org.jahia.modules.formidable.quarantine.store.HeldStates;
import org.jahia.modules.formidable.quarantine.store.QuarantineStore;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.jahia.services.mail.MailMessage;
import org.jahia.services.mail.MailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.jcr.RepositoryException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The review digest: one e-mail per pass that moved submissions to review, to the addresses of the site, with the
 * form, the time of intake and the reason of each, never a value; nothing for an empty list, a mail service that is
 * off, or a pass that moved none.
 */
class ReviewDigestSenderTest {

    private static final String SITE = "digitall";
    private static final String FORM = "6a1f0c3e-0000-4000-8000-000000000001";
    private static final Instant RECEIVED = Instant.parse("2026-11-30T09:15:00Z");
    private static final String CONTEXT = "/dx";
    private static final String HELD = FORM + "/2026/11/30/held-1";
    private static final String CHECK_FAILED = "CHECK_FAILED";
    private static final String MANAGERS = "managers@example.com";
    private static final String SITE_TITLE = "Digitall";

    private DigestSources sources;
    private QuarantineStore store;
    private CheckStore checkStore;
    private MailService mail;
    private ReviewDigestSender sender;

    @BeforeEach
    void setUp() throws Exception {
        sources = mock(DigestSources.class);
        store = mock(QuarantineStore.class);
        checkStore = mock(CheckStore.class);
        mail = mock(MailService.class);
        when(mail.isEnabled()).thenReturn(true);
        when(mail.defaultSender()).thenReturn("noreply@example.com");
        when(sources.site(SITE)).thenReturn(Optional.of(site(SITE_TITLE, List.of(MANAGERS))));
        when(sources.formTitle(SITE, FORM, Locale.ENGLISH)).thenReturn(Optional.of("Contact"));
        sender = newSender(Map.of());
    }

    private ReviewDigestSender newSender(Map<String, Object> config) {
        ReviewDigestSender created = new ReviewDigestSender(sources, DigestTexts.ofTheModule(), () -> CONTEXT);
        created.setStore(store);
        created.setCheckStore(checkStore);
        created.bindMailService(mail);
        created.configure(Configs.of(DigestConfig.class, config));
        return created;
    }

    private static DigestSite site(String title, List<String> addresses) {
        return new DigestSite(title, addresses, Locale.ENGLISH, "www.digitall.example");
    }

    /** A submission that the pass moved to review, held under the given path, with the reason of its decision. */
    private RunReport.Processed toReview(String path, String reason) throws QuarantineStoreException {
        when(store.heldRecord(path)).thenReturn(Optional.of(new HeldRecord(path, FORM, SITE, HeldStates.NEEDS_REVIEW,
                RECEIVED, 1, null, 0, List.of("message"), List.of(), true, List.of(), RECEIVED)));
        when(checkStore.decision(path)).thenReturn(Optional.of(new DecisionRecord(reason, "item0", "remoteCheck",
                null, null, RECEIVED)));
        return new RunReport.Processed(path, FORM, HeldStates.HELD, HeldStates.NEEDS_REVIEW, null);
    }

    private static RunReport report(RunReport.Processed... processed) {
        return new RunReport(SITE, null, List.of(processed));
    }

    private MailMessage sent() {
        ArgumentCaptor<MailMessage> message = ArgumentCaptor.forClass(MailMessage.class);
        verify(mail).sendMessage(message.capture());
        return message.getValue();
    }

    @Test
    void aPassThatMovedOneSubmissionToReviewSendsOneDigestWithItsFormDateAndReason() throws Exception {
        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        MailMessage message = sent();
        assertEquals(MANAGERS, message.getTo());
        assertEquals("noreply@example.com", message.getFrom());
        assertEquals("Quarantine of Digitall: 1 submissions to review", message.getSubject());
        assertTrue(message.getTextBody().contains("- Contact | 2026-11-30 09:15 UTC | CHECK_FAILED"),
                message.getTextBody());
        assertTrue(message.getHtmlBody().contains(">Contact</td>"), message.getHtmlBody());
        assertTrue(message.getHtmlBody().contains(
                "href=\"https://www.digitall.example/dx/jahia/jcontent/digitall/en/apps/formidableQuarantine\""));
    }

    @Test
    void theDigestHoldsNoValueNoFileNameAndNoItemOfTheSubmission() throws Exception {
        sender.afterRun(report(toReview(HELD, "FILE_WITHHELD")));

        MailMessage message = sent();
        for (String body : List.of(message.getTextBody(), message.getHtmlBody())) {
            assertFalse(body.contains("message"), "a field name is in the digest");
            assertFalse(body.contains("item0"), "an item is in the digest");
            assertFalse(body.contains("remoteCheck"), "a check node is in the digest");
            assertFalse(body.contains("held-1"), "the path is in the digest");
        }
    }

    @Test
    void severalSubmissionsMakeOneDigestThatCountsThemAll() throws Exception {
        sender.afterRun(report(toReview(HELD, CHECK_FAILED),
                toReview(FORM + "/2026/11/30/held-2", "ATTEMPTS_EXHAUSTED")));

        MailMessage message = sent();
        assertEquals("Quarantine of Digitall: 2 submissions to review", message.getSubject());
        assertTrue(message.getTextBody().contains(CHECK_FAILED));
        assertTrue(message.getTextBody().contains("ATTEMPTS_EXHAUSTED"));
        assertFalse(message.getTextBody().contains("more submissions"));
    }

    @Test
    void theListStopsAtTheCapAndSaysHowManyMore() throws Exception {
        sender = newSender(Map.of("maxEntries", 2));
        List<RunReport.Processed> processed = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            processed.add(toReview(FORM + "/2026/11/30/held-" + i, "REVIEW_" + i));
        }

        sender.afterRun(new RunReport(SITE, null, processed));

        MailMessage message = sent();
        assertEquals("Quarantine of Digitall: 5 submissions to review", message.getSubject());
        assertTrue(message.getTextBody().contains("REVIEW_1"));
        assertFalse(message.getTextBody().contains("REVIEW_2"), "the list goes past the cap");
        assertTrue(message.getTextBody().contains("And 3 more submissions"), message.getTextBody());
        assertEquals(2, message.getHtmlBody().split("<tr><td").length - 1);
    }

    @Test
    void theTitlesThatAnEditorWroteAreEscapedInTheHtmlBody() throws Exception {
        when(sources.site(SITE)).thenReturn(Optional.of(site("A & \"B\" <i>", List.of(MANAGERS))));
        when(sources.formTitle(SITE, FORM, Locale.ENGLISH))
                .thenReturn(Optional.of("<script>alert('x')</script>"));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        String html = sent().getHtmlBody();
        assertFalse(html.contains("<script>"), html);
        assertFalse(html.contains("<i>"), html);
        assertTrue(html.contains("&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt;"), html);
        assertTrue(html.contains("A &amp; &quot;B&quot; &lt;i&gt;"), html);
    }

    @Test
    void aLineBreakInTheTitleOfTheSiteNeverReachesTheSubject() throws Exception {
        when(sources.site(SITE)).thenReturn(Optional.of(site("Digitall\r\nBcc: someone@example.com",
                List.of(MANAGERS))));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        String subject = sent().getSubject();
        assertFalse(subject.contains("\n") || subject.contains("\r"), subject);
    }

    @Test
    void anEmptyAddressListSendsNothing() throws Exception {
        when(sources.site(SITE)).thenReturn(Optional.of(site(SITE_TITLE, List.of())));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        verify(mail, never()).sendMessage(any(MailMessage.class));
    }

    @Test
    void aValueThatIsNotAnAddressIsLeftOutAndCannotAddAHeader() throws Exception {
        when(sources.site(SITE)).thenReturn(Optional.of(site(SITE_TITLE,
                List.of(" managers@example.com ", "not an address", "a@example.com\nBcc: b@example.com"))));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        assertEquals(MANAGERS, sent().getTo());
    }

    @Test
    void aMailServiceThatIsOffSendsNothingAndFailsNothing() throws Exception {
        when(mail.isEnabled()).thenReturn(false);

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));
        sender.afterRun(report(toReview(FORM + "/2026/11/30/held-2", CHECK_FAILED)));

        verify(mail, never()).sendMessage(any(MailMessage.class));
    }

    @Test
    void noMailServiceSendsNothing() throws Exception {
        sender.unbindMailService(mail);

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        verify(mail, never()).sendMessage(any(MailMessage.class));
    }

    @Test
    void aPassThatMovedNoSubmissionToReviewSendsNothingAndReadsNothing() {
        sender.afterRun(report(
                new RunReport.Processed(FORM + "/a", FORM, HeldStates.HELD, HeldStates.COMPLETED, null),
                new RunReport.Processed(FORM + "/b", FORM, HeldStates.CHECKING, HeldStates.CHECKING, null),
                new RunReport.Processed(FORM + "/c", FORM, HeldStates.HELD, HeldStates.REJECTED, null)));

        verifyNoInteractions(sources, store, checkStore, mail);
    }

    @Test
    void aSubmissionThatAnotherRunMovedToReviewIsNotInTheDigest() {
        sender.afterRun(report(new RunReport.Processed(FORM + "/a", FORM, HeldStates.CHECKING,
                HeldStates.NEEDS_REVIEW, "moved by another run or operation")));

        verifyNoInteractions(mail);
    }

    @Test
    void aRecordThatCannotBeReadLeavesItsColumnsEmptyAndTheDigestStillGoesOut() throws Exception {
        String path = HELD;
        when(store.heldRecord(path)).thenThrow(new QuarantineStoreException("unreadable"));
        when(sources.formTitle(anyString(), anyString(), any(Locale.class))).thenThrow(new RepositoryException("gone"));

        sender.afterRun(report(new RunReport.Processed(path, FORM, HeldStates.HELD, HeldStates.NEEDS_REVIEW, null)));

        assertTrue(sent().getTextBody().contains("- " + FORM + " | - | -"));
    }

    @Test
    void aSiteThatCannotBeReadSendsNothingAndThrowsNothing() throws Exception {
        when(sources.site(SITE)).thenThrow(new RepositoryException("down"));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        verify(mail, never()).sendMessage(any(MailMessage.class));
    }

    @Test
    void aFailureToSendIsLoggedAndNeverThrown() throws Exception {
        doThrow(new IllegalStateException("smtp")).when(mail).sendMessage(any(MailMessage.class));
        RunReport report = report(toReview(HELD, CHECK_FAILED));

        sender.afterRun(report);

        verify(mail).sendMessage(any(MailMessage.class));
    }

    @Test
    void theLinkUsesTheConfiguredServerAndTheContextPath() {
        ReviewDigestSender configured = newSender(Map.of("serverUrl", "https://cms.example.com/"));

        assertEquals("https://cms.example.com/dx/jahia/jcontent/digitall/fr/apps/formidableQuarantine",
                configured.link(SITE, new DigestSite(SITE_TITLE, List.of(), Locale.FRENCH, "ignored")));
    }

    @Test
    void theLinkAtTheRootHasNoContextPath() {
        ReviewDigestSender atRoot = new ReviewDigestSender(sources, DigestTexts.ofTheModule(), () -> "");
        atRoot.configure(Configs.of(DigestConfig.class, Map.of()));

        assertEquals("https://www.digitall.example/jahia/jcontent/digitall/en/apps/formidableQuarantine",
                atRoot.link(SITE, site(SITE_TITLE, List.of())));
    }
}
