package org.jahia.modules.formidable.quarantine.digest;

import org.jahia.bin.Jahia;
import org.jahia.modules.formidable.quarantine.api.RunReport;
import org.jahia.modules.formidable.quarantine.store.CheckStore;
import org.jahia.modules.formidable.quarantine.store.DecisionRecord;
import org.jahia.modules.formidable.quarantine.store.HeldRecord;
import org.jahia.modules.formidable.quarantine.store.HeldStates;
import org.jahia.modules.formidable.quarantine.store.QuarantineStore;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.jahia.services.mail.MailMessage;
import org.jahia.services.mail.MailService;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.metatype.annotations.Designate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.RepositoryException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The review digest of the module, sent with the mail service of Jahia. After a pass of the run of a site, it sends one
 * e-mail to the addresses of the site settings when at least one submission of the pass entered {@code needsReview}:
 * the site, the count, and for each submission, up to the cap, the title of the form, the time of intake and the
 * reason code, with a link to the manager screen of the site. It never writes a value, a file name or a field of a
 * submission. A site with no address, and a mail service that is missing or off, get no e-mail; the second is logged
 * once at INFO until an e-mail goes out again. A failure to read or to send is logged, and never reaches the run.
 */
@Component(service = ReviewDigest.class, configurationPid = ReviewDigestSender.PID, immediate = true)
@Designate(ocd = DigestConfig.class)
public class ReviewDigestSender implements ReviewDigest {

    private static final Logger log = LoggerFactory.getLogger(ReviewDigestSender.class);

    /** The PID of the configuration of the digest. */
    public static final String PID = "org.jahia.modules.formidable.quarantine.digest";
    /** The property of {@code fmdbqmix:quarantineSite} that holds the addresses of the digest. */
    public static final String ADDRESSES = "digestAddresses";
    static final int DEFAULT_MAX_ENTRIES = 50;
    /** An address of the site settings: the constraint of {@link #ADDRESSES} in the CND, applied again at send. */
    static final Pattern ADDRESS = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,63}");
    /** The route of the manager screen in jContent, after the context path: the site, then the language. */
    static final String ROUTE = "/jahia/jcontent/%s/%s/apps/formidableQuarantine";

    private final DigestSources sources;
    private final DigestTexts texts;
    private final Supplier<String> contextPath;
    private final AtomicReference<String> serverUrl = new AtomicReference<>("");
    private final AtomicInteger maxEntries = new AtomicInteger(DEFAULT_MAX_ENTRIES);
    private final AtomicBoolean mailOffLogged = new AtomicBoolean();
    private volatile MailService mailService;
    private QuarantineStore store;
    private CheckStore checkStore;

    public ReviewDigestSender() {
        this(new JcrDigestSources(), DigestTexts.ofTheModule(), Jahia::getContextPath);
    }

    ReviewDigestSender(DigestSources sources, DigestTexts texts, Supplier<String> contextPath) {
        this.sources = sources;
        this.texts = texts;
        this.contextPath = contextPath;
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            unbind = "unbindMailService")
    public void bindMailService(MailService service) {
        this.mailService = service;
    }

    public void unbindMailService(MailService service) {
        if (this.mailService == service) {
            this.mailService = null;
        }
    }

    @Reference
    public void setStore(QuarantineStore store) {
        this.store = store;
    }

    @Reference
    public void setCheckStore(CheckStore checkStore) {
        this.checkStore = checkStore;
    }

    @Activate
    @Modified
    public void configure(DigestConfig config) {
        String url = config.serverUrl() == null ? "" : config.serverUrl().trim();
        serverUrl.set(url.endsWith("/") ? url.substring(0, url.length() - 1) : url);
        maxEntries.set(Math.max(1, config.maxEntries()));
    }

    @Override
    public void afterRun(RunReport report) {
        try {
            send(report);
        } catch (RepositoryException e) {
            log.warn("Review digest of site {}: the site could not be read, no e-mail: {}", report.siteKey(),
                    e.getMessage());
        } catch (RuntimeException e) {
            // the class alone: the message of an unexpected failure is not ours to log
            if (log.isWarnEnabled()) {
                log.warn("Review digest of site {}: failed with {}, no e-mail", report.siteKey(),
                        e.getClass().getName());
            }
        }
    }

    private void send(RunReport report) throws RepositoryException {
        List<RunReport.Processed> entered = report.processed().stream().filter(ReviewDigestSender::enteredReview)
                .toList();
        if (entered.isEmpty()) {
            return;
        }
        String siteKey = report.siteKey();
        Optional<DigestSite> found = sources.site(siteKey);
        if (found.isEmpty()) {
            return;
        }
        DigestSite site = found.get();
        List<String> to = addresses(siteKey, site);
        if (to.isEmpty()) {
            log.debug("Review digest of site {}: no address in the site settings, no e-mail", siteKey);
            return;
        }
        MailService mail = mailService;
        if (mail == null || !mail.isEnabled()) {
            if (mailOffLogged.compareAndSet(false, true)) {
                log.info("Review digest of site {}: the mail service is not configured or not enabled, no e-mail",
                        siteKey);
            }
            return;
        }
        List<DigestEntry> entries = new ArrayList<>();
        Map<String, String> titles = new HashMap<>();
        for (RunReport.Processed one : entered.subList(0, Math.min(entered.size(), maxEntries.get()))) {
            entries.add(entry(siteKey, site.language(), one, titles));
        }
        DigestMail digest = DigestMail.write(site, entries, entered.size(), link(siteKey, site), texts);
        MailMessage message = new MailMessage();
        message.setTo(String.join(",", to));
        message.setFrom(mail.defaultSender());
        message.setSubject(digest.subject());
        message.setTextBody(digest.text());
        message.setHtmlBody(digest.html());
        mail.sendMessage(message);
        mailOffLogged.set(false);
        if (log.isInfoEnabled()) {
            log.info("Review digest of site {}: {} submissions entered review, e-mail sent to {} addresses", siteKey,
                    entered.size(), to.size());
        }
    }

    /** A submission that this pass moved to review, and not one that another run or an operation moved. */
    static boolean enteredReview(RunReport.Processed processed) {
        return HeldStates.NEEDS_REVIEW.equals(processed.state()) && !HeldStates.NEEDS_REVIEW.equals(processed.from())
                && processed.error() == null;
    }

    /** The addresses of the site that are addresses: another value is left out and logged, never quoted. */
    static List<String> addresses(String siteKey, DigestSite site) {
        List<String> valid = new ArrayList<>();
        int refused = 0;
        for (String address : site.addresses()) {
            String trimmed = address == null ? "" : address.trim();
            if (ADDRESS.matcher(trimmed).matches()) {
                valid.add(trimmed);
            } else {
                refused++;
            }
        }
        if (refused > 0) {
            log.warn("Review digest of site {}: {} values of {} are not e-mail addresses, left out", siteKey, refused,
                    ADDRESSES);
        }
        return valid;
    }

    /**
     * One submission of the digest. A record, a decision or a form that cannot be read leaves its column empty: the
     * digest still goes out.
     */
    private DigestEntry entry(String siteKey, Locale language, RunReport.Processed one, Map<String, String> titles) {
        String title = titles.computeIfAbsent(one.formId(), formId -> formTitle(siteKey, formId, language));
        HeldRecord held = null;
        DecisionRecord decision = null;
        try {
            held = store.heldRecord(one.path()).orElse(null);
            decision = checkStore.decision(one.path()).orElse(null);
        } catch (QuarantineStoreException e) {
            log.warn("Review digest of site {}: held submission {} could not be read: {}", siteKey, one.path(),
                    e.getMessage());
        }
        return new DigestEntry(title, held == null ? null : held.createdAt(),
                decision == null ? null : decision.reason());
    }

    private String formTitle(String siteKey, String formId, Locale language) {
        try {
            return sources.formTitle(siteKey, formId, language).orElse(formId);
        } catch (RepositoryException e) {
            log.warn("Review digest of site {}: form {} could not be read: {}", siteKey, formId, e.getMessage());
            return formId;
        }
    }

    /** The manager screen of the site: the server, the context path, then the route of jContent. */
    String link(String siteKey, DigestSite site) {
        String server = serverUrl.get();
        if (server.isEmpty()) {
            server = "https://" + site.serverName();
        }
        String context = contextPath.get();
        return server + (context == null ? "" : context) + String.format(ROUTE, siteKey, site.language());
    }
}
