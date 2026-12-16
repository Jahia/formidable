package org.jahia.modules.formidable.engine.actions.form.email;

import org.jahia.modules.formidable.engine.actions.form.ContentDispositionUtils;
import org.jahia.modules.formidable.engine.actions.common.FieldEscaper;
import org.jahia.modules.formidable.engine.actions.common.TemplateInterpolator;
import org.jahia.modules.formidable.engine.actions.field.FieldActionDispatcher;
import org.jahia.modules.formidable.engine.api.FormAction;
import org.jahia.modules.formidable.engine.api.FormActionException;
import org.jahia.modules.formidable.engine.api.SubmittedFile;
import org.jahia.modules.formidable.engine.api.FmdbNodeType;
import org.jahia.modules.formidable.engine.config.uploads.UploadsConfigService;
import org.jahia.modules.formidable.engine.util.JcrProps;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.mail.MailMessage;
import org.jahia.services.mail.MailService;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.activation.DataHandler;
import javax.jcr.RepositoryException;
import javax.mail.util.ByteArrayDataSource;
import javax.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * Sends the submitted form content by email, optionally with uploaded files attached.
 *
 * The contributor configures on the fmdb:emailContentAction node:
 *   - {@code to}                  – recipient address
 *   - {@code from}                – optional sender override
 *   - {@code attachFiles}         – whether validated uploaded files should be attached
 *   - {@code maxAttachmentSizeMb} – per-attachment size cap for this email action, never above the server file limit
 *
 * A file over the cap is left out: a WARN line names its field, and the body names the file. So is a file that cannot
 * be attached. Two files whose attachment names match keep both: the second gets a numbered name.
 *
 * The email subject is derived from the submitted form title.
 */
@Component(service = FormAction.class)
public class SendEmailContentFormAction implements FormAction {

    private static final Logger log = LoggerFactory.getLogger(SendEmailContentFormAction.class);

    private static final String DEFAULT_SUBJECT = "Form submission";

    static final String NOT_ATTACHED_KEY = "fmdb_emailContentAction.fileNotAttached";
    static final String NOT_ATTACHED_PLACEHOLDER = "name";
    static final String NOT_ATTACHED_TEXT = "The file \"${name}\" was not attached to this e-mail because of its size.";
    static final String NOT_READ_KEY = "fmdb_emailContentAction.fileNotRead";
    static final String NOT_READ_TEXT = "The file \"${name}\" could not be attached to this e-mail.";

    private MailService mailService;
    private UploadsConfigService configService;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC, unbind = "unbindMailService")
    protected void bindMailService(MailService service) {
        this.mailService = service;
    }

    protected void unbindMailService(MailService service) {
        if (this.mailService == service) {
            this.mailService = null;
        }
    }

    @Reference
    protected void setConfigService(UploadsConfigService service) {
        this.configService = service;
    }

    @Override
    public String getNodeType() {
        return FmdbNodeType.EMAIL_CONTENT_ACTION;
    }

    @Override
    public void execute(
            JCRNodeWrapper actionNode,
            HttpServletRequest req,
            JCRSessionWrapper session,
            Map<String, List<String>> parameters,
            List<SubmittedFile> files
    ) throws FormActionException {
        if (mailService == null || !mailService.isEnabled()) {
            throw FormActionException.serverError("MailService is unavailable or disabled. Check Jahia SMTP configuration.");
        }

        String to = FieldEscaper.headerSafe(JcrProps.string(actionNode, "to", ""));
        if (to.isBlank()) {
            throw FormActionException.serverError(FmdbNodeType.EMAIL_CONTENT_ACTION + " is missing a 'to' address.");
        }

        // The addresses the mail service would refuse later, in the background, are left out here and
        // logged (EmailAddresses): a typo costs an e-mail, never the submission.
        Optional<String> recipients = EmailAddresses.recipients(FmdbNodeType.EMAIL_CONTENT_ACTION, actionNode.getPath(), to);
        if (recipients.isEmpty()) {
            return;
        }
        String sentTo = recipients.get();
        String from = EmailAddresses.sender(FmdbNodeType.EMAIL_CONTENT_ACTION, actionNode.getPath(),
                FieldEscaper.headerSafe(JcrProps.string(actionNode, "from", "")), mailService.defaultSender());
        String subject = FieldEscaper.headerSafe(resolveFormSubject(actionNode));

        MailMessage message = new MailMessage();
        message.setTo(sentTo);
        message.setFrom(from);
        message.setSubject(subject.isBlank() ? DEFAULT_SUBJECT : subject);

        Attachments attachments = Attachments.NONE;
        if (JcrProps.bool(actionNode, "attachFiles", false)) {
            attachments = buildAttachments(actionNode, files);
            message.setAttachments(attachments.attached());
        }
        Locale locale = attachments.allAttached() ? null : submissionLocale(actionNode, session);
        message.setTextBody(buildTextBody(subject, parameters, attachments.notAttachedLines(locale, FieldEscaper::plainText)));
        message.setHtmlBody(buildHtmlBody(subject, parameters, attachments.notAttachedLines(locale, FieldEscaper::html)));

        try {
            // Note: Jahia's MailService.sendMessage() queues the message through a Camel route.
            // SMTP delivery failures on the asynchronous delivery path are logged by Jahia/Camel
            // and do not propagate back to this call site. The catch block below only handles
            // synchronous failures raised while invoking the mail service.
            mailService.sendMessage(message);
            log.debug("Email content sent to '{}' with subject '{}'", sentTo, subject);
        } catch (Exception e) {
            throw FormActionException.serverError(
                    "Failed to send form content email to '" + to + "': " + e.getMessage(),
                    e
            );
        }
    }

    private static String resolveFormSubject(JCRNodeWrapper actionNode) {
        try {
            JCRNodeWrapper actionsNode = actionNode.getParent();
            if (actionsNode == null) {
                return DEFAULT_SUBJECT;
            }
            JCRNodeWrapper formNode = actionsNode.getParent();
            if (formNode == null) {
                return DEFAULT_SUBJECT;
            }

            String title = JcrProps.string(formNode, "jcr:title", "");
            if (!title.isBlank()) {
                return title;
            }

            String displayableName = formNode.getDisplayableName();
            if (displayableName != null && !displayableName.isBlank()) {
                return displayableName;
            }
        } catch (RepositoryException e) {
            log.debug("Could not resolve form subject from action node '{}': {}", actionNode.getPath(), e.getMessage());
        }
        return DEFAULT_SUBJECT;
    }

    private static String buildTextBody(String subject, Map<String, List<String>> parameters, List<String> notAttached) {
        StringBuilder body = new StringBuilder();
        if (subject != null && !subject.isBlank()) {
            body.append(subject).append("\n\n");
        }

        for (Map.Entry<String, List<String>> entry : parameters.entrySet()) {
            body.append(entry.getKey())
                    .append(": ")
                    .append(joinValues(entry.getValue()))
                    .append("\n");
        }
        if (!notAttached.isEmpty()) {
            body.append("\n");
            notAttached.forEach(line -> body.append(line).append("\n"));
        }
        return body.toString();
    }

    private static String buildHtmlBody(String subject, Map<String, List<String>> parameters, List<String> notAttached) {
        StringBuilder body = new StringBuilder();
        body.append("<html><body>");
        body.append("<h2>").append(FieldEscaper.html(subject)).append("</h2>");
        body.append("<table border=\"1\" cellspacing=\"0\" cellpadding=\"6\">");

        for (Map.Entry<String, List<String>> entry : parameters.entrySet()) {
            body.append("<tr><th align=\"left\">")
                    .append(FieldEscaper.html(entry.getKey()))
                    .append("</th><td>")
                    .append(htmlEscapeJoinedValues(entry.getValue()))
                    .append("</td></tr>");
        }

        body.append("</table>");
        notAttached.forEach(line -> body.append("<p>").append(line).append("</p>"));
        body.append("</body></html>");
        return body.toString();
    }

    /**
     * One line per file left out of the e-mail, in the submission's language, each escaped whole for its body:
     * the sentence names the file and gives no link to it.
     */
    static List<String> notAttachedLines(List<String> fileNames, Locale locale, UnaryOperator<String> escaper) {
        return leftOutLines(fileNames, NOT_ATTACHED_KEY, NOT_ATTACHED_TEXT, locale, escaper);
    }

    private static List<String> leftOutLines(List<String> fileNames, String key, String fallback, Locale locale,
            UnaryOperator<String> escaper) {
        if (fileNames.isEmpty()) {
            return List.of();
        }
        String template = FieldActionDispatcher.bundleText(key, locale, fallback);
        return fileNames.stream()
                .map(name -> escaper.apply(TemplateInterpolator.interpolate(
                        template, Map.of(NOT_ATTACHED_PLACEHOLDER, List.of(FieldEscaper.plainText(name))), FieldEscaper::plainText)))
                .toList();
    }

    /**
     * The language of the submission: the language of the visitor's session when the engine hands one, in a request; else
     * the language of the session of the action node, which the engine opens in the submission's language, after release
     * too. Null when the session that is read has no language or cannot be read, which gives the English line.
     */
    private static Locale submissionLocale(JCRNodeWrapper actionNode, JCRSessionWrapper session) {
        if (session != null) {
            return session.getLocale();
        }
        try {
            JCRSessionWrapper actionSession = actionNode.getSession();
            return actionSession == null ? null : actionSession.getLocale();
        } catch (RepositoryException e) {
            if (log.isWarnEnabled()) {
                log.warn("Could not read the language of the session of action node '{}', so a line about a file left out of "
                        + "the e-mail is in English: {}", actionNode.getPath(), e.getMessage());
            }
            return null;
        }
    }

    /**
     * The files attached to the e-mail, by name, the names of those the attachment limit left out, and the names of
     * those that could not be attached.
     */
    record Attachments(Map<String, DataHandler> attached, List<String> leftOutNames, List<String> notReadNames) {

        static final Attachments NONE = new Attachments(Map.of(), List.of(), List.of());

        boolean allAttached() {
            return leftOutNames.isEmpty() && notReadNames.isEmpty();
        }

        /** The lines of the body: the files over the limit first, then the files that could not be attached. */
        List<String> notAttachedLines(Locale locale, UnaryOperator<String> escaper) {
            List<String> lines = new ArrayList<>(SendEmailContentFormAction.notAttachedLines(leftOutNames, locale, escaper));
            lines.addAll(leftOutLines(notReadNames, NOT_READ_KEY, NOT_READ_TEXT, locale, escaper));
            return lines;
        }
    }

    private Attachments buildAttachments(
            JCRNodeWrapper actionNode,
            List<SubmittedFile> files
    ) {
        long configuredBytes = readMaxAttachmentSizeBytes(actionNode);
        long effectiveMaxBytes = Math.min(configuredBytes, configService.getUploadMaxFileSizeBytes());
        Map<String, DataHandler> attachments = new LinkedHashMap<>();
        Set<String> usedNames = new HashSet<>();
        List<String> leftOut = new ArrayList<>();
        List<String> notRead = new ArrayList<>();

        for (SubmittedFile file : files) {
            // size() reads the stored length; data() clones the whole array, so it is
            // called once per kept attachment, never for a mere size check.
            if (file.size() > effectiveMaxBytes) {
                if (log.isWarnEnabled()) {
                    log.warn("File of field '{}' left out of the e-mail of {}: {} bytes, over the attachment limit of {} bytes.",
                            file.fieldName(), actionNode.getPath(), file.size(), effectiveMaxBytes);
                }
                leftOut.add(file.originalName());
                continue;
            }
            try {
                ByteArrayDataSource dataSource = readFile(file);
                String attachmentName = uniqueName(ContentDispositionUtils.toRfc6266FilenameFallback(file.originalName()), usedNames);
                dataSource.setName(attachmentName);
                attachments.put(attachmentName, new DataHandler(dataSource));
            } catch (Exception e) {
                if (log.isWarnEnabled()) {
                    log.warn("File of field '{}' left out of the e-mail of {}: it could not be attached ({}).",
                            file.fieldName(), actionNode.getPath(), e.getClass().getSimpleName());
                }
                notRead.add(file.originalName());
            }
        }

        return new Attachments(attachments, leftOut, notRead);
    }

    /** The content of one file, to attach: package-private so a test can make it fail. */
    ByteArrayDataSource readFile(SubmittedFile file) {
        return new ByteArrayDataSource(file.data(), file.mimeType());
    }

    /**
     * The name, or the first free {@code base (n).ext} from 2 on, compared without case: a mail client saves the
     * attachments of one e-mail side by side, and two of them with one name would hide one.
     */
    static String uniqueName(String name, Set<String> usedNames) {
        String candidate = name;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        for (int n = 2; !usedNames.add(candidate.toLowerCase(Locale.ROOT)); n++) {
            candidate = base + " (" + n + ")" + extension;
        }
        return candidate;
    }

    private static String joinValues(List<String> values) {
        if (values == null || values.isEmpty()) {
            return "";
        }
        return values.stream()
                .map(FieldEscaper::plainText)
                .collect(Collectors.joining(", "));
    }

    private static String htmlEscapeJoinedValues(List<String> values) {
        if (values == null || values.isEmpty()) {
            return "";
        }
        return values.stream()
                .map(FieldEscaper::html)
                .collect(Collectors.joining("<br/>"));
    }

    private static long readMaxAttachmentSizeBytes(JCRNodeWrapper actionNode) {
        long configuredMb = JcrProps.longValue(actionNode, "maxAttachmentSizeMb", 10L);

        if (configuredMb <= 0) {
            configuredMb = 1L;
        }
        return configuredMb * 1024L * 1024L;
    }

}
