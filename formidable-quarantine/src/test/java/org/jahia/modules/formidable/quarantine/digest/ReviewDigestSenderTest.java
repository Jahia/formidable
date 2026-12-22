package org.jahia.modules.formidable.quarantine.digest;

import org.jahia.modules.formidable.quarantine.Configs;
import org.jahia.modules.formidable.quarantine.api.RunReport;
import org.jahia.modules.formidable.quarantine.store.CheckStore;
import org.jahia.modules.formidable.quarantine.store.DecisionRecord;
import org.jahia.modules.formidable.quarantine.store.HeldRecord;
import org.jahia.modules.formidable.quarantine.store.HeldStates;
import org.jahia.modules.formidable.quarantine.store.ItemRecord;
import org.jahia.modules.formidable.quarantine.store.QuarantineStore;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.jahia.services.mail.MailMessage;
import org.jahia.services.mail.MailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.Logger;

import javax.jcr.RepositoryException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The review digest: after a pass that moved submissions to review, one e-mail to each manager of the site, with the
 * form, the time of intake and the reason of each, never a value; nothing for a site with no manager that has an
 * address, a mail service that is off, or a pass that moved none.
 */
class ReviewDigestSenderTest {

    private static final String SITE = "digitall";
    private static final String FORM = "6a1f0c3e-0000-4000-8000-000000000001";
    private static final Instant RECEIVED = Instant.parse("2026-11-30T09:15:00Z");
    /** The time of the move to review and of the decision: the digest shows the time of intake, never this one. */
    private static final Instant MOVED_AT = Instant.parse("2026-11-30T11:40:00Z");
    private static final String CONTEXT = "/dx";
    private static final String HELD = FORM + "/2026/11/30/held-1";
    private static final String HELD_2 = FORM + "/2026/11/30/held-2";
    private static final String CHECK_FAILED = "CHECK_FAILED";
    private static final String MANAGERS = "managers@example.com";
    private static final String SITE_TITLE = "Digitall";
    private static final String SERVER = "www.digitall.example";
    private static final String MAIL_OFF = "mail service is not configured";
    private static final String SERVER_URL = "serverUrl";
    private static final String ITEM = "item0";
    private static final String CHECK_NODE = "remoteCheck";

    private DigestSources sources;
    private QuarantineStore store;
    private CheckStore checkStore;
    private MailService mail;
    private Logger log;
    private ReviewDigestSender sender;

    @BeforeEach
    void setUp() throws Exception {
        sources = mock(DigestSources.class);
        store = mock(QuarantineStore.class);
        checkStore = mock(CheckStore.class);
        mail = mock(MailService.class);
        log = mock(Logger.class);
        when(mail.isEnabled()).thenReturn(true);
        when(mail.defaultSender()).thenReturn("noreply@example.com");
        when(sources.site(SITE)).thenReturn(Optional.of(site(SITE_TITLE)));
        when(sources.managerAddresses(SITE)).thenReturn(List.of(MANAGERS));
        when(sources.formTitle(SITE, FORM, Locale.ENGLISH)).thenReturn(Optional.of("Contact"));
        sender = newSender(Map.of());
    }

    private ReviewDigestSender newSender(Map<String, Object> config) {
        ReviewDigestSender created = new ReviewDigestSender(sources, DigestTexts.ofTheModule(), () -> CONTEXT, log);
        created.setStore(store);
        created.setCheckStore(checkStore);
        created.bindMailService(mail);
        created.configure(Configs.of(DigestConfig.class, config));
        return created;
    }

    private static DigestSite site(String title) {
        return new DigestSite(title, Locale.ENGLISH, SERVER);
    }

    /**
     * A submission that the pass moved to review, held under the given path, with the reason of its decision. Its
     * record names a field, a sensitive field and a file that the submitter sent, which no digest may show.
     */
    private RunReport.Processed toReview(String path, String reason) throws QuarantineStoreException {
        when(store.heldRecord(path)).thenReturn(Optional.of(new HeldRecord(path, FORM, SITE, HeldStates.NEEDS_REVIEW,
                RECEIVED, 1, null, 0, List.of("message"), List.of("password"), true,
                List.of(new ItemRecord(ITEM, "attachment", "passport-scan.pdf", "application/pdf", 10, "ab12", true)),
                MOVED_AT)));
        when(checkStore.decision(path)).thenReturn(Optional.of(new DecisionRecord(reason, ITEM, CHECK_NODE,
                null, null, MOVED_AT)));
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

    private List<MailMessage> sentAll(int count) {
        ArgumentCaptor<MailMessage> message = ArgumentCaptor.forClass(MailMessage.class);
        verify(mail, times(count)).sendMessage(message.capture());
        return message.getAllValues();
    }

    @Test
    void aPassThatMovedOneSubmissionToReviewSendsOneDigestWithItsFormDateAndReason() throws Exception {
        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        MailMessage message = sent();
        assertEquals(MANAGERS, message.getTo());
        assertEquals("noreply@example.com", message.getFrom());
        assertEquals("Quarantine of Digitall: 1 submission to review", message.getSubject());
        assertTrue(message.getTextBody().startsWith("1 submission of the site Digitall entered review"),
                message.getTextBody());
        assertTrue(message.getTextBody().contains("- Contact | 2026-11-30 09:15 UTC | CHECK_FAILED"),
                message.getTextBody());
        assertTrue(message.getHtmlBody().contains(">Contact</td>"), message.getHtmlBody());
        assertTrue(message.getHtmlBody().contains(
                "href=\"https://www.digitall.example/dx/jahia/jcontent/digitall/en/apps/formidableQuarantine\""));
    }

    @Test
    void aSiteInFrenchGetsItsDigestInFrenchWithTheFrenchTitleOfTheForm() throws Exception {
        when(sources.site(SITE)).thenReturn(Optional.of(new DigestSite(SITE_TITLE, Locale.FRENCH, SERVER)));
        when(sources.formTitle(SITE, FORM, Locale.FRENCH)).thenReturn(Optional.of("Nous contacter"));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED), toReview(HELD_2, CHECK_FAILED)));

        MailMessage message = sent();
        assertEquals("Quarantaine de Digitall : 2 soumissions à examiner", message.getSubject());
        assertTrue(message.getTextBody().contains("- Nous contacter | "), message.getTextBody());
        assertTrue(message.getHtmlBody().contains(">Formulaire</th>"), message.getHtmlBody());
        assertTrue(message.getHtmlBody().contains("/dx/jahia/jcontent/digitall/fr/apps/formidableQuarantine"));
    }

    @Test
    void theDigestHoldsNoValueNoFileNameAndNoItemOfTheSubmission() throws Exception {
        sender.afterRun(report(toReview(HELD, "FILE_WITHHELD")));

        MailMessage message = sent();
        for (String body : List.of(message.getSubject(), message.getTextBody(), message.getHtmlBody())) {
            assertFalse(body.contains("passport-scan"), "a file name is in the digest");
            assertFalse(body.contains("attachment"), "a field of a file is in the digest");
            assertFalse(body.contains("message"), "a field name is in the digest");
            assertFalse(body.contains("password"), "a sensitive field is in the digest");
            assertFalse(body.contains(ITEM), "an item is in the digest");
            assertFalse(body.contains(CHECK_NODE), "a check node is in the digest");
            assertFalse(body.contains("held-1"), "the path is in the digest");
        }
    }

    @Test
    void severalSubmissionsMakeOneDigestThatCountsThemAll() throws Exception {
        sender.afterRun(report(toReview(HELD, CHECK_FAILED), toReview(HELD_2, "ATTEMPTS_EXHAUSTED")));

        MailMessage message = sent();
        assertEquals("Quarantine of Digitall: 2 submissions to review", message.getSubject());
        assertTrue(message.getTextBody().contains(CHECK_FAILED));
        assertTrue(message.getTextBody().contains("ATTEMPTS_EXHAUSTED"));
        assertFalse(message.getTextBody().contains("more submission"));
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
    void oneSubmissionPastTheCapIsNamedInTheSingular() throws Exception {
        sender = newSender(Map.of("maxEntries", 1));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED), toReview(HELD_2, CHECK_FAILED)));

        assertTrue(sent().getTextBody().contains("And 1 more submission:"));
    }

    @Test
    void aDigestWhoseCountIsBelowItsEntriesIsRefused() {
        DigestSite site = site(SITE_TITLE);
        List<DigestEntry> entries = List.of(new DigestEntry("A", null, null), new DigestEntry("B", null, null));
        DigestTexts texts = DigestTexts.ofTheModule();

        assertThrows(IllegalArgumentException.class, () -> DigestMail.write(site, entries, 1, null, texts));
    }

    @Test
    void theTitlesThatAnEditorWroteAreEscapedInTheHtmlBody() throws Exception {
        when(sources.site(SITE)).thenReturn(Optional.of(site("A & \"B\" <i>")));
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
        when(sources.site(SITE)).thenReturn(Optional.of(site("Digitall\r\nBcc: someone@example.com")));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        String subject = sent().getSubject();
        assertFalse(subject.contains("\n") || subject.contains("\r"), subject);
    }

    @Test
    void eachManagerGetsAnEMailOfItsOwnWithItsAddressAloneAndTheSameDigest() throws Exception {
        when(sources.managerAddresses(SITE)).thenReturn(List.of("ada@example.com", "grace@example.com"));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        List<MailMessage> messages = sentAll(2);
        assertEquals(List.of("ada@example.com", "grace@example.com"), messages.stream().map(MailMessage::getTo)
                .toList());
        for (MailMessage message : messages) {
            assertNull(message.getCc(), "a copy to another recipient");
            assertNull(message.getBcc(), "a blind copy to another recipient");
            assertEquals(messages.get(0).getSubject(), message.getSubject());
            assertEquals(messages.get(0).getTextBody(), message.getTextBody());
        }
    }

    @Test
    void anAddressThatTwoManagersShareGetsOneEMail() throws Exception {
        when(sources.managerAddresses(SITE)).thenReturn(List.of("Team@Example.com", "team@example.com ", MANAGERS));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        assertEquals(List.of("Team@Example.com", MANAGERS), sentAll(2).stream().map(MailMessage::getTo).toList());
    }

    @Test
    void aFailedEMailToOneManagerIsLoggedAndTheNextManagerStillGetsItsOwn() throws Exception {
        when(sources.managerAddresses(SITE)).thenReturn(List.of("ada@example.com", "grace@example.com"));
        when(log.isWarnEnabled()).thenReturn(true);
        when(log.isInfoEnabled()).thenReturn(true);
        doThrow(new IllegalStateException("refused ada@example.com")).doNothing().when(mail)
                .sendMessage(any(MailMessage.class));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        assertEquals("grace@example.com", sentAll(2).get(1).getTo());
        verify(log).warn(contains("the e-mail to a manager failed"), eq(SITE),
                eq(IllegalStateException.class.getName()));
        verify(log, never()).warn(anyString(), eq(SITE), contains("ada@"));
        verify(log).info(contains("queued for {} of {} managers"), eq(SITE), eq(1), eq(1), eq(2));
    }

    @Test
    void aSiteWithNoManagerThatHasAnAddressSendsNothingAndIsLogged() throws Exception {
        when(sources.managerAddresses(SITE)).thenReturn(List.of());

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        verify(mail, never()).sendMessage(any(MailMessage.class));
        verify(log).info(contains("no manager of the site has an e-mail address"), eq(SITE));
    }

    @Test
    void aValueThatIsNotAnAddressIsLeftOutAndCannotAddAHeader() throws Exception {
        when(sources.managerAddresses(SITE)).thenReturn(
                List.of(" managers@example.com ", "not an address", "a@example.com\nBcc: b@example.com"));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        assertEquals(MANAGERS, sent().getTo());
        verify(log).warn(contains("are not addresses"), eq(SITE), eq(2));
    }

    @Test
    void anAddressWhoseLocalPartStartsEndsOrDoublesADotIsLeftOut() throws Exception {
        when(sources.managerAddresses(SITE)).thenReturn(
                List.of("john..doe@example.com", ".x@example.com", "x.@example.com", "jo.doe@example.com"));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        assertEquals("jo.doe@example.com", sent().getTo());
    }

    @Test
    void anAddressIsOneLocalPartAndADomainOfAtLeastTwoLabelsEndingInLetters() {
        for (String accepted : List.of("a@b.co", "jo.doe+tag@mail.example.com", "x_y%z@a-b.example.org",
                "a@1.example.museum")) {
            assertTrue(ReviewDigestSender.isAddress(accepted), accepted);
        }
        for (String refused : List.of("", "a", "@b.co", "a@", "a@b", "a@b.c", "a@@b.co", "a@b@c.co", "a@b..co",
                "a@.b.co", "a@b.co.", "a@b.c0", "a b@c.co", "a@b.co\nBcc: x@y.zz", "a.@b.co", ".a@b.co", "a..b@c.co",
                "a@b." + "c".repeat(64))) {
            assertFalse(ReviewDigestSender.isAddress(refused), refused);
        }
    }

    @Test
    void aMailServiceThatIsOffSendsNothingAndIsLoggedOnceUntilAnEMailGoesOutAgain() throws Exception {
        when(mail.isEnabled()).thenReturn(false);

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));
        sender.afterRun(report(toReview(HELD_2, CHECK_FAILED)));

        verify(mail, never()).sendMessage(any(MailMessage.class));
        verify(log, times(1)).info(contains(MAIL_OFF), eq(SITE));

        when(mail.isEnabled()).thenReturn(true);
        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));
        when(mail.isEnabled()).thenReturn(false);
        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        verify(log, times(2)).info(contains(MAIL_OFF), eq(SITE));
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
                HeldStates.NEEDS_REVIEW, RunReport.Processed.MOVED)));

        verifyNoInteractions(mail);
    }

    @Test
    void aSubmissionThatWasInReviewBeforeThePassIsNotInTheDigest() {
        sender.afterRun(report(new RunReport.Processed(FORM + "/a", FORM, HeldStates.NEEDS_REVIEW,
                HeldStates.NEEDS_REVIEW, null)));

        verifyNoInteractions(mail);
    }

    @Test
    void aMoveToReviewThatCommittedAndThenFailedIsInTheDigest() throws Exception {
        toReview(HELD, CHECK_FAILED);

        sender.afterRun(report(new RunReport.Processed(HELD, FORM, HeldStates.CHECKING, HeldStates.NEEDS_REVIEW,
                "QuarantineStoreException: the audit could not be written")));

        assertTrue(sent().getTextBody().contains("- Contact | 2026-11-30 09:15 UTC | CHECK_FAILED"));
    }

    @Test
    void aRecordThatCannotBeReadLeavesItsColumnsEmptyAndTheDigestStillGoesOut() throws Exception {
        when(store.heldRecord(HELD)).thenThrow(new QuarantineStoreException("unreadable"));
        when(sources.formTitle(anyString(), anyString(), any(Locale.class))).thenThrow(new RepositoryException("gone"));

        sender.afterRun(report(new RunReport.Processed(HELD, FORM, HeldStates.HELD, HeldStates.NEEDS_REVIEW, null)));

        assertTrue(sent().getTextBody().contains("- " + FORM + " | - | -"));
    }

    @Test
    void eachColumnIsReadOnItsOwnAndAnUnexpectedFailureBlanksOnlyItsColumn() throws Exception {
        when(store.heldRecord(HELD)).thenThrow(new IllegalStateException("broken wrapper"));
        when(checkStore.decision(HELD)).thenReturn(Optional.of(new DecisionRecord(CHECK_FAILED, ITEM, CHECK_NODE,
                null, null, RECEIVED)));
        when(sources.formTitle(SITE, FORM, Locale.ENGLISH)).thenThrow(new IllegalStateException("broken form"));

        sender.afterRun(report(new RunReport.Processed(HELD, FORM, HeldStates.HELD, HeldStates.NEEDS_REVIEW, null)));

        assertTrue(sent().getTextBody().contains("- " + FORM + " | - | CHECK_FAILED"));
    }

    @Test
    void aSiteThatCannotBeReadSendsNothingAndThrowsNothing() throws Exception {
        when(sources.site(SITE)).thenThrow(new RepositoryException("down"));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        verify(mail, never()).sendMessage(any(MailMessage.class));
    }

    @Test
    void aSiteThatIsGoneSendsNothingAndIsLogged() throws Exception {
        when(sources.site(SITE)).thenReturn(Optional.empty());
        when(log.isInfoEnabled()).thenReturn(true);

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        verify(mail, never()).sendMessage(any(MailMessage.class));
        verify(log).info(contains("the site is gone"), eq(SITE), eq(1));
    }

    @Test
    void anUnexpectedFailureToReadTheManagersIsLoggedAndNeverThrown() throws Exception {
        when(sources.managerAddresses(SITE)).thenThrow(new IllegalStateException("broken acl"));
        when(log.isWarnEnabled()).thenReturn(true);
        RunReport report = report(toReview(HELD, CHECK_FAILED));

        sender.afterRun(report);

        verify(mail, never()).sendMessage(any(MailMessage.class));
        verify(log).warn(contains("no e-mail"), eq(SITE), eq(IllegalStateException.class.getName()));
    }

    @Test
    void managersThatCannotBeReadSendNothingAndThrowNothing() throws Exception {
        when(sources.managerAddresses(SITE)).thenThrow(new RepositoryException("down"));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        verify(mail, never()).sendMessage(any(MailMessage.class));
        verify(log).warn(contains("could not be read"), eq(SITE), eq("down"));
    }

    @Test
    void theLinkUsesTheConfiguredServerAndTheContextPath() {
        ReviewDigestSender configured = newSender(Map.of(SERVER_URL, "https://cms.example.com/"));

        assertEquals("https://cms.example.com/dx/jahia/jcontent/digitall/fr/apps/formidableQuarantine",
                configured.link(SITE, new DigestSite(SITE_TITLE, Locale.FRENCH, "ignored")));
    }

    @Test
    void aServerUrlThatHoldsAPathKeepsItsServerAndThePathOfJahiaOnce() {
        ReviewDigestSender configured = newSender(Map.of(SERVER_URL, "https://cms.example.com:8443/dx/"));

        assertEquals("https://cms.example.com:8443/dx/jahia/jcontent/digitall/en/apps/formidableQuarantine",
                configured.link(SITE, site(SITE_TITLE)));
    }

    @Test
    void aServerUrlWithNoHttpSchemeNoHostOrAUserIsLeftOutForTheServerNameOfTheSite() {
        for (String refused : List.of("cms.example.com", "ftp://cms.example.com", "javascript:alert(1)", "http://",
                "https:cms.example.com", "https://cms.example.com:84a3", "https://deploy:s3cret@cms.example.com")) {
            ReviewDigestSender configured = newSender(Map.of(SERVER_URL, refused));

            assertEquals("https://www.digitall.example/dx/jahia/jcontent/digitall/en/apps/formidableQuarantine",
                    configured.link(SITE, site(SITE_TITLE)), refused);
        }
        verify(log, times(7)).warn(contains("serverUrl is not an http or https URL"));
        verify(log, never()).warn(contains("s3cret"));
    }

    @Test
    void aSiteWithNoServerNameAndNoServerUrlGetsADigestWithNoLink() throws Exception {
        when(sources.site(SITE)).thenReturn(Optional.of(new DigestSite(SITE_TITLE, Locale.ENGLISH, " ")));

        sender.afterRun(report(toReview(HELD, CHECK_FAILED)));

        MailMessage message = sent();
        assertFalse(message.getHtmlBody().contains("href="), message.getHtmlBody());
        assertFalse(message.getTextBody().contains("Open the quarantine"), message.getTextBody());
        assertNull(sender.link(SITE, new DigestSite(SITE_TITLE, Locale.ENGLISH, null)));
        verify(log, times(2)).info(contains("no link"), eq(SITE));
    }

    @Test
    void theLinkAtTheRootHasNoContextPath() {
        ReviewDigestSender atRoot = new ReviewDigestSender(sources, DigestTexts.ofTheModule(), () -> "", log);
        atRoot.configure(Configs.of(DigestConfig.class, Map.of()));

        assertEquals("https://www.digitall.example/jahia/jcontent/digitall/en/apps/formidableQuarantine",
                atRoot.link(SITE, site(SITE_TITLE)));
    }

    /** The screen decodes the site of its route, so the link encodes it as one segment of the path. */
    @Test
    void theLinkEncodesTheSiteKeyAsOneSegmentOfThePath() {
        assertEquals("https://www.digitall.example/dx/jahia/jcontent/o%27site%20100%25%23%3F/en/apps/formidableQuarantine",
                sender.link("o'site 100%#?", site(SITE_TITLE)));
        assertEquals("https://www.digitall.example/dx/jahia/jcontent/caf%C3%A9.a/en/apps/formidableQuarantine",
                sender.link("café.a", site(SITE_TITLE)));
    }
}
