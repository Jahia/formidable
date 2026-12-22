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
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The review digest of the module, sent with the mail service of Jahia. After a pass of the run of a site, it sends the
 * digest to each manager of the site when at least one submission of the pass entered {@code needsReview}: one e-mail
 * per address, so that no recipient reads another. It holds the site, the count, and for each submission, up to the
 * cap, the title of the form, the time of intake and the reason code, with a link to the manager screen of the site
 * when a server is known. It never writes a value, a file name or a field of a submission. A site with no manager that
 * has an address, and a mail service that is missing or off, get no e-mail; the second is logged once at INFO until an
 * e-mail goes out again. A failure to read or to send is logged, and never reaches the run.
 */
@Component(service = ReviewDigest.class, configurationPid = ReviewDigestSender.PID, immediate = true)
@Designate(ocd = DigestConfig.class)
public class ReviewDigestSender implements ReviewDigest {

    /** The PID of the configuration of the digest. */
    public static final String PID = "org.jahia.modules.formidable.quarantine.digest";
    static final int DEFAULT_MAX_ENTRIES = 50;
    /** A dot-separated part of the local part of an address. */
    private static final Pattern LOCAL_LABEL = Pattern.compile("[A-Za-z0-9_%+-]+");
    /** A dot-separated label of the domain of an address. */
    private static final Pattern DOMAIN_LABEL = Pattern.compile("[A-Za-z0-9-]+");
    /** The last label of the domain of an address. */
    private static final Pattern TOP_LABEL = Pattern.compile("[A-Za-z]{2,63}");
    /** The route of the manager screen in jContent, after the context path: the site, then the language. */
    static final String ROUTE = "/jahia/jcontent/%s/%s/apps/formidableQuarantine";
    private static final String SERVER_URL_REFUSED = "Review digest: serverUrl is not an http or https URL with a host "
            + "and no user, the server name of each site is used";

    private final Logger log;
    private final DigestSources sources;
    private final DigestTexts texts;
    private final Supplier<String> contextPath;
    private volatile String serverUrl = "";
    private volatile int maxEntries = DEFAULT_MAX_ENTRIES;
    private final AtomicBoolean mailOffLogged = new AtomicBoolean();
    private final AtomicReference<MailService> mailService = new AtomicReference<>();
    private QuarantineStore store;
    private CheckStore checkStore;

    public ReviewDigestSender() {
        this(new JcrDigestSources(), DigestTexts.ofTheModule(), Jahia::getContextPath,
                LoggerFactory.getLogger(ReviewDigestSender.class));
    }

    ReviewDigestSender(DigestSources sources, DigestTexts texts, Supplier<String> contextPath, Logger log) {
        this.sources = sources;
        this.texts = texts;
        this.contextPath = contextPath;
        this.log = log;
    }

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            unbind = "unbindMailService")
    public void bindMailService(MailService service) {
        mailService.set(service);
    }

    public void unbindMailService(MailService service) {
        mailService.compareAndSet(service, null);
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
        serverUrl = server(config.serverUrl());
        maxEntries = Math.max(1, config.maxEntries());
    }

    /**
     * The scheme and the authority of an {@code http} or {@code https} server URL. A path is left out, because the link
     * adds the context path; any other value is logged and gives the server name of the site.
     */
    private String server(String configured) {
        String url = configured == null ? "" : configured.trim();
        if (url.isEmpty()) {
            return "";
        }
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            if (uri.getHost() == null || uri.getUserInfo() != null
                    || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
                // the value is not quoted: it may hold a user and a password
                log.warn(SERVER_URL_REFUSED);
                return "";
            }
            String path = uri.getRawPath();
            if (path != null && !path.isEmpty() && !"/".equals(path)) {
                log.warn("Review digest: the path of serverUrl is left out, the context path of Jahia follows the "
                        + "server");
            }
            return scheme.toLowerCase(Locale.ROOT) + "://" + uri.getHost() + (uri.getPort() < 0 ? "" : ":"
                    + uri.getPort());
        } catch (URISyntaxException e) {
            log.warn(SERVER_URL_REFUSED);
            return "";
        }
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
            if (log.isInfoEnabled()) {
                log.info("Review digest of site {}: the site is gone, no e-mail for {} submissions", siteKey,
                        entered.size());
            }
            return;
        }
        DigestSite site = found.get();
        List<String> to = addresses(siteKey, sources.managerAddresses(siteKey));
        if (to.isEmpty()) {
            log.info("Review digest of site {}: no manager of the site has an e-mail address, no e-mail", siteKey);
            return;
        }
        MailService mail = mailService.get();
        if (mail == null || !mail.isEnabled()) {
            if (mailOffLogged.compareAndSet(false, true)) {
                log.info("Review digest of site {}: the mail service is not configured or not enabled, no e-mail",
                        siteKey);
            }
            return;
        }
        List<DigestEntry> entries = new ArrayList<>();
        Map<String, String> titles = new HashMap<>();
        for (RunReport.Processed one : entered.subList(0, Math.min(entered.size(), maxEntries))) {
            entries.add(entry(siteKey, site.language(), one, titles));
        }
        DigestMail digest = DigestMail.write(site, entries, entered.size(), link(siteKey, site), texts);
        int queued = sendToEach(siteKey, mail, to, digest);
        if (queued > 0) {
            mailOffLogged.set(false);
        }
        if (log.isInfoEnabled()) {
            log.info("Review digest of site {}: {} submissions entered review, e-mail queued for {} of {} managers",
                    siteKey, entered.size(), queued, to.size());
        }
    }

    /** The digest to each address, one e-mail each, and how many the mail service took. */
    private int sendToEach(String siteKey, MailService mail, List<String> to, DigestMail digest) {
        String from = mail.defaultSender();
        int queued = 0;
        for (String address : to) {
            if (sendTo(siteKey, mail, from, address, digest)) {
                queued++;
            }
        }
        return queued;
    }

    /** One e-mail of the digest, to the address alone. A failure is logged, and the next address still gets its own. */
    private boolean sendTo(String siteKey, MailService mail, String from, String address, DigestMail digest) {
        MailMessage message = new MailMessage();
        message.setTo(address);
        message.setFrom(from);
        message.setSubject(digest.subject());
        message.setTextBody(digest.text());
        message.setHtmlBody(digest.html());
        try {
            mail.sendMessage(message);
            return true;
        } catch (RuntimeException e) {
            // the class alone: the message of the mail service may quote the address
            if (log.isWarnEnabled()) {
                log.warn("Review digest of site {}: the e-mail to a manager failed with {}", siteKey,
                        e.getClass().getName());
            }
            return false;
        }
    }

    /**
     * A submission that this pass moved to review: not one that was in review before the pass, nor one that another
     * run or an operation moved first. A move that committed and then failed is in it.
     */
    static boolean enteredReview(RunReport.Processed processed) {
        return HeldStates.NEEDS_REVIEW.equals(processed.state()) && !HeldStates.NEEDS_REVIEW.equals(processed.from())
                && !RunReport.Processed.MOVED.equals(processed.error());
    }

    /**
     * The addresses of the managers that are addresses, each once whatever its case: another value is left out and
     * logged, never quoted.
     */
    List<String> addresses(String siteKey, List<String> managers) {
        Map<String, String> valid = new LinkedHashMap<>();
        int refused = 0;
        for (String address : managers) {
            String trimmed = address == null ? "" : address.trim();
            if (isAddress(trimmed)) {
                valid.putIfAbsent(trimmed.toLowerCase(Locale.ROOT), trimmed);
            } else {
                refused++;
            }
        }
        if (refused > 0) {
            log.warn("Review digest of site {}: the e-mail addresses of {} managers are not addresses, left out",
                    siteKey, refused);
        }
        return new ArrayList<>(valid.values());
    }

    /**
     * An address that the digest sends to, which a user wrote in a profile, so it is checked at send. Stricter than the
     * user editor on the dots of the local part, which the strict parse of the mail service refuses at the start, at
     * the end or doubled. One {@code @}; a local part of non-empty dot-separated parts; a domain of at least two
     * non-empty labels, the last one of 2 to 63 letters.
     */
    static boolean isAddress(String value) {
        int at = value.indexOf('@');
        if (at < 0 || at != value.lastIndexOf('@')) {
            return false;
        }
        String[] domain = value.substring(at + 1).split("\\.", -1);
        return domain.length >= 2 && allMatch(value.substring(0, at).split("\\.", -1), LOCAL_LABEL, 0)
                && allMatch(domain, DOMAIN_LABEL, 1) && TOP_LABEL.matcher(domain[domain.length - 1]).matches();
    }

    /** Whether each label but the last {@code skipLast} matches the pattern. */
    private static boolean allMatch(String[] labels, Pattern label, int skipLast) {
        for (int i = 0; i < labels.length - skipLast; i++) {
            if (!label.matcher(labels[i]).matches()) {
                return false;
            }
        }
        return true;
    }

    /**
     * One submission of the digest. A record or a decision that cannot be read leaves its own column empty, and a form
     * that cannot be read is named by its identifier: the digest still goes out.
     */
    private DigestEntry entry(String siteKey, Locale language, RunReport.Processed one, Map<String, String> titles) {
        String title = titles.computeIfAbsent(one.formId(), formId -> formTitle(siteKey, formId, language));
        return new DigestEntry(title, receivedAt(siteKey, one.path()), reason(siteKey, one.path()));
    }

    private Instant receivedAt(String siteKey, String path) {
        try {
            return store.heldRecord(path).map(HeldRecord::createdAt).orElse(null);
        } catch (QuarantineStoreException | RuntimeException e) {
            unreadable(siteKey, "held submission " + path, e);
            return null;
        }
    }

    private String reason(String siteKey, String path) {
        try {
            return checkStore.decision(path).map(DecisionRecord::reason).orElse(null);
        } catch (QuarantineStoreException | RuntimeException e) {
            unreadable(siteKey, "decision of " + path, e);
            return null;
        }
    }

    private String formTitle(String siteKey, String formId, Locale language) {
        try {
            return sources.formTitle(siteKey, formId, language).orElse(formId);
        } catch (RepositoryException | RuntimeException e) {
            unreadable(siteKey, "form " + formId, e);
            return formId;
        }
    }

    /** A read that failed: the message of a store or a repository, the class alone of an unexpected failure. */
    private void unreadable(String siteKey, String what, Exception e) {
        if (log.isWarnEnabled()) {
            log.warn("Review digest of site {}: the {} could not be read: {}", siteKey, what,
                    e instanceof RuntimeException ? e.getClass().getName() : e.getMessage());
        }
    }

    /**
     * The manager screen of the site: the server, the context path, then the route of jContent. With no server URL
     * and no server name, there is no link.
     */
    String link(String siteKey, DigestSite site) {
        String server = serverUrl;
        if (server.isEmpty()) {
            if (site.serverName() == null || site.serverName().isBlank()) {
                log.info("Review digest of site {}: no link, the site has no server name and serverUrl is not set",
                        siteKey);
                return null;
            }
            server = "https://" + site.serverName().trim();
        }
        String context = contextPath.get();
        return server + (context == null ? "" : context)
                + String.format(ROUTE, pathSegment(siteKey), site.language());
    }

    /** URLEncoder writes a space as {@code +}, which a path reads as itself. */
    private static String pathSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
