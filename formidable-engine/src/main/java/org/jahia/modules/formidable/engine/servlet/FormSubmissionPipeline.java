package org.jahia.modules.formidable.engine.servlet;

import org.apache.commons.fileupload.servlet.ServletFileUpload;
import org.jahia.modules.formidable.engine.api.AcceptedSubmission;
import org.jahia.modules.formidable.engine.api.ContextualFormAction;
import org.jahia.modules.formidable.engine.api.FieldActionRequest;
import org.jahia.modules.formidable.engine.api.FormAction;
import org.jahia.modules.formidable.engine.api.FormActionContext;
import org.jahia.modules.formidable.engine.api.FormActionResult;
import org.jahia.modules.formidable.engine.api.HeldSubmission;
import org.jahia.modules.formidable.engine.api.RedirectTargets;
import org.jahia.modules.formidable.engine.api.SensitiveFields;
import org.jahia.modules.formidable.engine.api.SubmissionHold;
import org.jahia.modules.formidable.engine.api.SubmissionHoldException;
import org.jahia.modules.formidable.engine.api.SubmissionOrigin;
import org.jahia.modules.formidable.engine.actions.field.FieldActionMessage;
import org.jahia.modules.formidable.engine.actions.field.FieldActionDispatcher;
import org.jahia.modules.formidable.engine.actions.field.ResolvedFieldAction;
import org.jahia.modules.formidable.engine.api.FormActionException;
import org.jahia.modules.formidable.engine.api.SubmittedFile;
import org.jahia.modules.formidable.engine.api.FmdbMixin;
import org.jahia.modules.formidable.engine.api.FmdbNodeName;
import org.jahia.modules.formidable.engine.config.captcha.CaptchaConfigService;
import org.jahia.modules.formidable.engine.config.fieldactions.FieldActionsConfigService;
import org.jahia.modules.formidable.engine.config.uploads.UploadsConfigService;
import org.jahia.modules.formidable.engine.logic.ConditionalLogicEvaluator;
import org.jahia.modules.formidable.engine.logic.LogicStateDeclaration;
import org.jahia.modules.formidable.engine.options.FormidableOptionsSourceService;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.usermanager.JahiaUserManagerService;
import org.jahia.settings.readonlymode.ReadOnlyModeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;

import static org.jahia.modules.formidable.engine.util.FormidableJcrConstants.WORKSPACE_LIVE;

/**
 * Executes the form submission pipeline in enforced order.
 * Each step either completes successfully or throws {@link SubmissionException},
 * which {@link FormSubmitServlet} translates into an opaque JSON error response.
 *
 * Pipeline order (zero bytes of the request stream are consumed before step 9):
 *
 *   1.  verifyMultipart          — content-type guard
 *   2.  readRoutingParams        — fid (validated as UUID) + lang from URL query params
 *   3.  guardContentLength       — early reject oversized requests when Content-Length is present
 *   4.  resolveFormNode          — JCR lookup in "live" workspace
 *   5.  verifyPlatformWritable   — reject if the platform is read-only and the form holds its uploads
 *                                  (fmdbmix:quarantine) or an action lacks fmdbmix:readOnlyCompatibleAction
 *   6.  verifyAuthentication     — reject Guest if fmdbmix:authenticatedOnlyForm is present
 *   7.  verifyCaptcha            — only if fmdbmix:captchaProtectedForm is present
 *   8.  collectFormFieldInfo     — build whitelist + types + choices + accept + constraints from JCR
 *   9.  parseMultipart           — first and only read of the stream; unknown fields discarded inline
 *   9a. separateSensitiveValues  — the values of the fmdbmix:sensitiveField fields are set apart, once validated: the
 *                                  logic, every action, enricher and log line read the public map, and only a
 *                                  ContextualFormAction or a field action that opts in receives a sensitive value
 *   10. validateLogicCoherence   — reject values for fields provably hidden by conditional logic
 *   11. validateRequired         — post-parse check for required fields (catches absent fields)
 *   11b. runFieldActions         — the blocking field actions run again server-side (FMDB-015 with messages)
 *   12. dispatchActions          — execute fmdb:actionList nodes in order; a ContextualFormAction may answer the browser
 *                                  (redirect, message). On a form that holds its uploads (fmdbmix:quarantine), no action
 *                                  of the list receives a file: the submission goes to the SubmissionHold service, which
 *                                  is asked before the first action whether it takes the form, or, with no upload, its
 *                                  actions after release run here
 */
class FormSubmissionPipeline {

    private static final Logger log = LoggerFactory.getLogger(FormSubmissionPipeline.class);

    /** The engine bundle's text for a field carrying more values than the step may judge, and its last-resort English. */
    static final String TOO_MANY_VALUES_KEY = "fmdb_fieldActions.tooManyValues";
    static final String TOO_MANY_VALUES_TEXT = "Too many answers were sent for this field to be checked. Please select fewer.";

    private static final String CAPTCHA_TOKEN_HEADER = "X-Formidable-Captcha-Token";

    /** What stands for the message of a throwable an action that held sensitive values threw, after its class name. */
    private static final String REDACTED = "%s (message removed: the action held sensitive values)";

    /**
     * Header carrying the browser's conditional-logic state declaration: base64-encoded
     * UTF-8 JSON (header values must stay ASCII; declared values may not be), parsed by
     * {@link LogicStateDeclaration}. Same transport pattern as the captcha token — request
     * metadata travels in headers, never among the form's own fields.
     */
    static final String LOGIC_STATE_HEADER = "X-Formidable-Logic-State";

    /**
     * A declaration only lists the provider references the form's rules read, so this is
     * already generous; anything larger is not a declaration and is ignored.
     */
    private static final int LOGIC_STATE_HEADER_MAX_CHARS = 16 * 1024;
    @FunctionalInterface
    interface FieldMetadataCollectorAdapter {
        FormFieldMetadataCollector.Result collect(String formId, Locale locale) throws RepositoryException;
    }

    @FunctionalInterface
    interface JcrTemplateProvider {
        JCRTemplate get();
    }

    @FunctionalInterface
    interface MultipartParserAdapter {
        FormDataParser.ParseResult parse(HttpServletRequest req,
                                         UploadsConfigService uploads,
                                         FormDataParser.FieldMetadata fieldMetadata)
                throws FormDataParser.ParseException;
    }

    @FunctionalInterface
    interface CurrentUserSessionProvider {
        JCRSessionWrapper get(Locale locale) throws RepositoryException;
    }

    @FunctionalInterface
    interface ReadOnlyStatusProvider {
        boolean isReadOnly();
    }

    /** The three configuration themes a submission reads: the upload bounds, the CAPTCHA, the field actions' cap. */
    record Themes(UploadsConfigService uploads, CaptchaConfigService captcha, FieldActionsConfigService fieldActions) {}

    private final UploadsConfigService uploads;
    private final CaptchaConfigService captcha;
    private final FieldActionsConfigService fieldActionsConfig;
    private final List<FormAction> formActions;
    private final FieldMetadataCollectorAdapter fieldMetadataCollector;
    private final JcrTemplateProvider jcrTemplateProvider;
    private final MultipartParserAdapter multipartParser;
    private final CurrentUserSessionProvider currentUserSessionProvider;
    private final ReadOnlyStatusProvider readOnlyStatusProvider;
    /**
     * Runs the field actions at step 11b; {@code null} when the runtime is not there, and no field action runs. Handed
     * over by the servlet through {@link #useFieldActions} rather than a constructor argument, as the response is.
     */
    private FieldActionDispatcher fieldActionDispatcher;

    // State accumulated as the pipeline progresses
    private String formId;
    private Locale locale;
    private JCRSessionWrapper session;
    private JCRNodeWrapper formNode;
    private FormFieldMetadataCollector.Result fieldMetadata;
    private FormDataParser.ParseResult parsed;
    private ConditionalLogicEvaluator logicEvaluator;
    private List<ResolvedAction> resolvedActions;
    private List<ResolvedAction> resolvedDeferredActions;
    /** Whether the form holds its uploads in quarantine, read once; {@code null} until asked. */
    private Boolean holdsUploads;
    /**
     * The service that holds a submission with its uploads; {@code null} when no module registers one, and a form that
     * holds its uploads then refuses a submission with an upload. Handed over by the servlet through {@link #useSubmissionHold}.
     */
    private SubmissionHold submissionHold;
    private HttpServletResponse response;
    /** The accepted values of the fields that are not sensitive: what the logic, every action, enricher and log line see. */
    private Map<String, List<String>> publicParameters;
    /** The accepted values of the sensitive fields: handed only to an action that opts in, never anywhere else. */
    private Map<String, List<String>> sensitiveParameters;
    /** What the contextual actions told the browser, first redirect and first message winning; empty until dispatched. */
    private FormActionResult browserInstruction = FormActionResult.none();

    FormSubmissionPipeline(Themes themes, List<FormAction> formActions,
                           FormidableOptionsSourceService optionsSourceService,
                           ReadOnlyStatusProvider readOnlyStatusProvider) {
        this(
                themes,
                formActions,
                (formId, locale) -> FormFieldMetadataCollector.collect(formId, locale, optionsSourceService),
                JCRTemplate::getInstance,
                FormDataParser::parseAll,
                locale -> JCRSessionFactory.getInstance().getCurrentUserSession(WORKSPACE_LIVE, locale),
                readOnlyStatusProvider
        );
    }

    FormSubmissionPipeline(Themes themes,
                           List<FormAction> formActions,
                           FieldMetadataCollectorAdapter fieldMetadataCollector,
                           JcrTemplateProvider jcrTemplateProvider,
                           MultipartParserAdapter multipartParser,
                           CurrentUserSessionProvider currentUserSessionProvider,
                           ReadOnlyStatusProvider readOnlyStatusProvider) {
        this.uploads = themes.uploads();
        this.captcha = themes.captcha();
        this.fieldActionsConfig = themes.fieldActions();
        this.formActions = formActions;
        this.fieldMetadataCollector = fieldMetadataCollector;
        this.jcrTemplateProvider = jcrTemplateProvider;
        this.multipartParser = multipartParser;
        this.currentUserSessionProvider = currentUserSessionProvider;
        this.readOnlyStatusProvider = readOnlyStatusProvider;
    }

    /**
     * A pipeline that runs no step: it holds what a released submission carries, for {@link #release} to run the
     * actions after release as step 12 runs the actions of a request.
     */
    private FormSubmissionPipeline(List<FormAction> formActions, JcrTemplateProvider jcrTemplateProvider,
                                   HeldSubmission submission) {
        this.uploads = null;
        this.captcha = null;
        this.fieldActionsConfig = null;
        this.formActions = formActions;
        this.fieldMetadataCollector = null;
        this.jcrTemplateProvider = jcrTemplateProvider;
        this.multipartParser = null;
        this.currentUserSessionProvider = null;
        this.readOnlyStatusProvider = null;
        this.formId = submission.formId();
        this.locale = submission.locale();
        this.publicParameters = submission.parameters();
        this.sensitiveParameters = submission.sensitiveParameters();
    }

    /** The hold service the servlet references; without it a form that holds its uploads refuses a submission with one. */
    void useSubmissionHold(SubmissionHold hold) {
        this.submissionHold = hold;
    }

    /** The field actions' dispatcher, from the runtime the servlet references; without it step 11b runs nothing. */
    void useFieldActions(FieldActionDispatcher dispatcher) {
        this.fieldActionDispatcher = dispatcher;
    }

    /**
     * The response the field actions render against (a field action written as a view renders in the visitor's
     * request and response). The servlet hands it over before {@link #run}; without it such an action is unavailable,
     * which its contributor's setting then decides. A setter rather than a run argument: {@code run(req)} is the entry
     * every fake pipeline of the tests overrides.
     */
    void useResponse(HttpServletResponse response) {
        this.response = response;
    }

    void run(HttpServletRequest req) throws SubmissionException {
        verifyMultipart(req);
        readRoutingParams(req);
        guardContentLength(req);
        resolveFormNode();
        verifyPlatformWritable();
        verifyAuthentication();
        verifyCaptcha(req);
        collectFormFieldInfo();
        parseMultipart(req);
        separateSensitiveValues();
        validateLogicCoherence(req);
        validateRequired();
        runFieldActions();
        dispatchActions(req);
    }

    /**
     * What the contextual actions asked the browser to do, for the servlet to put in the body once {@link #run}
     * returned: the first redirect and the first message, in action-list order. Never {@code null}.
     */
    FormActionResult browserInstruction() {
        return browserInstruction;
    }

    /**
     * What the pipeline accepted, for the response enrichers the servlet calls once {@link #run}
     * returned: the live form node, its site, the locale and the validated parameters — declared,
     * non-file, non-sensitive fields only: files and sensitive values never leave the pipeline.
     *
     * @throws IllegalStateException before a run accepted a submission
     */
    AcceptedSubmission accepted() throws RepositoryException {
        if (formNode == null || publicParameters == null) {
            throw new IllegalStateException("the pipeline has not accepted a submission");
        }
        return new AcceptedSubmission(formNode, formNode.getResolveSite().getSiteKey(), locale, publicParameters);
    }

    // --- Steps ---

    private void verifyMultipart(HttpServletRequest req) throws SubmissionException {
        if (!ServletFileUpload.isMultipartContent(req)) {
            throw new SubmissionException(ErrorCode.FMDB_001, "Content-Type is not multipart/form-data");
        }
    }

    private void readRoutingParams(HttpServletRequest req) throws SubmissionException {
        formId = req.getParameter("fid");
        if (formId == null || formId.isBlank()) {
            throw new SubmissionException(ErrorCode.FMDB_002, "Missing required URL parameter 'fid'");
        }
        try {
            UUID.fromString(formId);
        } catch (IllegalArgumentException e) {
            throw new SubmissionException(ErrorCode.FMDB_002, "'fid' is not a valid UUID: " + formId);
        }
        String langParam = req.getParameter("lang");
        if (langParam == null || langParam.isBlank()) {
            locale = Locale.ENGLISH;
            return;
        }
        locale = Locale.forLanguageTag(langParam);
        // forLanguageTag never throws: garbage comes back as the empty ROOT locale,
        // which would silently drift through every locale-aware step. Reject it instead.
        if (locale.getLanguage().isEmpty()) {
            throw new SubmissionException(ErrorCode.FMDB_002, "'lang' is not a valid language tag: " + langParam);
        }
    }

    void guardContentLength(HttpServletRequest req) throws SubmissionException {
        long contentLength = req.getContentLengthLong();
        // Early-reject optimization only: chunked requests legitimately report -1 here.
        // The definitive request-size enforcement still happens later in FormDataParser
        // via ServletFileUpload.setSizeMax(...) when the multipart stream is consumed.
        long limit = uploads.getUploadMaxRequestSizeBytes();
        if (contentLength > limit) {
            throw new SubmissionException(ErrorCode.FMDB_003,
                    "Content-Length " + contentLength + " exceeds the request limit of " + limit + " bytes",
                    UploadRefusal.requestTooLarge(limit), null);
        }
    }

    private void resolveFormNode() throws SubmissionException {
        try {
            session = currentUserSessionProvider.get(locale);
            formNode = session.getNodeByIdentifier(formId);
            // The identifier is caller-supplied: any readable live node resolves, but every
            // downstream step is written for a form. Reject other types with the same code
            // as a missing node, so the response does not disclose what the UUID points at.
            if (!formNode.isNodeType(FmdbMixin.FORM_ROOT)) {
                throw new SubmissionException(ErrorCode.FMDB_004, "Not a form: " + formId);
            }
        } catch (RepositoryException e) {
            throw new SubmissionException(ErrorCode.FMDB_004, "Form node not found: " + formId, e);
        }
    }

    /**
     * Rejects the submission when the platform is in read-only mode and at least one of the
     * form's actions is presumed to write to the repository — i.e. its node type does not
     * carry {@code fmdbmix:readOnlyCompatibleAction}. Runs before authentication and CAPTCHA:
     * during a maintenance window there is no point contacting the CAPTCHA provider for a
     * submission that cannot be persisted. Forms whose actions all declare read-only
     * compatibility (e.g. email-only forms) keep working normally. A form that holds its uploads
     * ({@code fmdbmix:quarantine}) is presumed to write whatever its actions: the hold stores a
     * submission with an upload, and this step runs before the body says whether one came.
     */
    private void verifyPlatformWritable() throws SubmissionException {
        if (!readOnlyStatusProvider.isReadOnly()) {
            return;
        }
        if (holdsUploads()) {
            throw new SubmissionException(ErrorCode.FMDB_014,
                    "Platform is in read-only mode and form '" + formId
                            + "' holds its uploads in quarantine, so it is presumed to write to the repository");
        }
        for (ResolvedAction action : actions()) {
            if (!action.readOnlyCompatible()) {
                throw new SubmissionException(ErrorCode.FMDB_014,
                        "Platform is in read-only mode and action '" + action.nodeType()
                                + "' of form '" + formId + "' is presumed to write to the repository");
            }
        }
    }

    private void verifyAuthentication() throws SubmissionException {
        boolean requiresAuth;
        try {
            requiresAuth = formNode.isNodeType(FmdbMixin.AUTHENTICATED_ONLY_FORM);
        } catch (RepositoryException e) {
            throw new SubmissionException(ErrorCode.FMDB_500,
                    "Cannot verify authentication requirement for form: " + formId,
                    e);
        }
        if (!requiresAuth) return;

        if (JahiaUserManagerService.isGuest(JCRSessionFactory.getInstance().getCurrentUser())) {
            log.warn("[FormSubmissionPipeline] Anonymous submission rejected on authenticated form.");
            throw new SubmissionException(ErrorCode.FMDB_009,
                    "Authentication required for form: " + formId);
        }
    }

    private void verifyCaptcha(HttpServletRequest req) throws SubmissionException {
        boolean hasCaptcha;
        try {
            hasCaptcha = formNode.isNodeType(FmdbMixin.CAPTCHA_PROTECTED_FORM);
        } catch (RepositoryException e) {
            throw new SubmissionException(ErrorCode.FMDB_500,
                    "Cannot verify CAPTCHA requirement for form: " + formId,
                    e);
        }
        if (!hasCaptcha) return;

        if (!captcha.isCaptchaVerificationConfigured()) {
            log.warn("[FormSubmissionPipeline] CAPTCHA mixin present on '{}' but server-side verification is not fully configured — blocking.",
                    formNode.getPath());
            throw new SubmissionException(ErrorCode.FMDB_005,
                    "CAPTCHA required but not configured (form: " + formId + ")");
        }
        String token = req.getHeader(CAPTCHA_TOKEN_HEADER);
        try {
            if (!captcha.verifyCaptcha(token, req.getRemoteAddr())) {
                throw new SubmissionException(ErrorCode.FMDB_006,
                        "CAPTCHA token invalid or absent (form: " + formId + ")");
            }
        } catch (CaptchaConfigService.CaptchaVerificationException e) {
            throw new SubmissionException(
                    ErrorCode.FMDB_500,
                    "CAPTCHA verification failed for technical reasons (form: " + formId + ")",
                    e
            );
        }
    }

    void collectFormFieldInfo() throws SubmissionException {
        try {
            fieldMetadata = fieldMetadataCollector.collect(formId, locale);
        } catch (RepositoryException e) {
            throw new SubmissionException(ErrorCode.FMDB_500,
                    "Cannot collect field metadata for form: " + formId,
                    e);
        }
    }

    void parseMultipart(HttpServletRequest req) throws SubmissionException {
        try {
            parsed = multipartParser.parse(req, uploads, fieldMetadata.toParserMetadata());
        } catch (FormDataParser.ParseException e) {
            ErrorCode code = switch (e.failureType()) {
                case VALIDATION -> ErrorCode.FMDB_010;
                case TECHNICAL -> ErrorCode.FMDB_007;
                case CONFIGURATION -> ErrorCode.FMDB_500;
                case FILE_TOO_LARGE -> ErrorCode.FMDB_019;
                case REQUEST_TOO_LARGE -> ErrorCode.FMDB_003;
                case TOO_MANY_FILES_IN_FIELD -> ErrorCode.FMDB_020;
                case TOO_MANY_FILES_IN_REQUEST -> ErrorCode.FMDB_021;
                case TOO_MANY_PARTS -> ErrorCode.FMDB_022;
            };
            throw new SubmissionException(code, e.getMessage(), e.upload(), e);
        }
    }

    /**
     * Step 9a — sets apart the values of the sensitive fields ({@code fmdbmix:sensitiveField}, a password), once and
     * for the rest of the run. From here on there are two maps: the public one the conditional logic, every plain
     * action, enricher and log line reads, and the sensitive one handed only to a {@link ContextualFormAction} whose
     * {@link ContextualFormAction#sensitiveFieldsConsumed} selects it. The field actions of a sensitive field that opt
     * in ({@link FieldActionDispatcher#runnable}) receive its value too, and the required check reads every value. Code
     * that does not opt in is not filtered after the fact: it is never handed the sensitive map, so a new action,
     * enricher or log line is safe without doing anything. Runs after the parse, which validated every value (length,
     * pattern). A sensitive value no action consumes is dropped here.
     *
     * <p>A password control sends one value: a sensitive field sent more than once is refused with FMDB-010, which
     * names the field and never its values.</p>
     */
    private void separateSensitiveValues() throws SubmissionException {
        Set<String> sensitive = fieldMetadata.sensitiveFields();
        if (sensitive.isEmpty()) {
            // a plain form sees no change: the public map is the parser's own, writable as before
            publicParameters = parsed.parameters();
            sensitiveParameters = Map.of();
            return;
        }
        Map<String, List<String>> open = new LinkedHashMap<>();
        Map<String, List<String>> secret = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : parsed.parameters().entrySet()) {
            String fieldName = entry.getKey();
            if (!sensitive.contains(fieldName)) {
                open.put(fieldName, entry.getValue());
            } else if (answers(entry.getValue()) > 1) {
                // blanks are not counted: two password fields of one name, one left empty, are an honest submission,
                // and the checks and sensitiveParameter() skip a blank value anyway
                log.warn("[FormSubmissionPipeline] Sensitive field '{}' carries {} non-blank values, where its control sends one.",
                        fieldName, answers(entry.getValue()));
                throw new SubmissionException(ErrorCode.FMDB_010,
                        "Sensitive field '" + fieldName + "' carries " + answers(entry.getValue())
                                + " non-blank values, where its control sends one.");
            } else {
                // only what the visitor typed: a consumer reading the map gets no blank entry, and an unanswered
                // sensitive field is no value to hand over
                List<String> typed = entry.getValue().stream().filter(value -> value != null && !value.isBlank()).toList();
                if (!typed.isEmpty()) {
                    secret.put(fieldName, typed);
                }
            }
        }
        publicParameters = open;
        sensitiveParameters = Collections.unmodifiableMap(secret);
        log.debug("[FormSubmissionPipeline] Sensitive fields set apart: {}", sensitive);
    }

    private static long answers(List<String> values) {
        return values.stream().filter(value -> value != null && !value.isBlank()).count();
    }

    /**
     * Rejects a submission that carries a value for a field the server can prove was
     * hidden. The verdict is only acted on when it is a measurement — computed from
     * submitted values and, for provider rules, from the state the browser declared in
     * the {@value #LOGIC_STATE_HEADER} header. An honest browser cannot trip this: a
     * hidden field's controls are disabled and disabled controls are not submitted. A
     * fail-safe verdict (no declaration, unknown operator…) keeps today's behaviour:
     * required validation skipped, values kept.
     *
     * This is a coherence check, not enforcement — the declaration is forgeable. What it
     * guarantees is that one single declared state backs every rule reading it, and that
     * a value smuggled into a provably hidden field is detected instead of stored.
     */
    private void validateLogicCoherence(HttpServletRequest req) throws SubmissionException {
        // A sensitive value is never an operand: without it, a rule sourced on such a field is a broken binding.
        logicEvaluator = new ConditionalLogicEvaluator(
                fieldMetadata.fieldLogicRules(),
                fieldMetadata.logicIdToFieldName(),
                fieldMetadata.fieldParentContainers(),
                publicParameters,
                readLogicStateDeclaration(req)
        );

        Set<String> submittedFieldNames = new LinkedHashSet<>();
        for (Map.Entry<String, List<String>> entry : parsed.parameters().entrySet()) {
            if (entry.getValue().stream().anyMatch(value -> value != null && !value.isBlank())) {
                submittedFieldNames.add(entry.getKey());
            }
        }
        for (FormDataParser.FormFile file : parsed.files()) {
            submittedFieldNames.add(file.fieldName());
        }

        for (String fieldName : submittedFieldNames) {
            if (logicEvaluator.visibility(fieldName) == ConditionalLogicEvaluator.Visibility.HIDDEN_MEASURED) {
                log.warn("[FormSubmissionPipeline] Field '{}' is provably hidden by conditional logic "
                        + "but the submission carries a value for it.", fieldName);
                throw new SubmissionException(ErrorCode.FMDB_013,
                        "Field '" + fieldName + "' is hidden by conditional logic but the submission "
                                + "carries a value for it.");
            }
        }
    }

    private static LogicStateDeclaration readLogicStateDeclaration(HttpServletRequest req) {
        String header = req.getHeader(LOGIC_STATE_HEADER);
        if (header == null || header.isBlank() || header.length() > LOGIC_STATE_HEADER_MAX_CHARS) {
            return LogicStateDeclaration.EMPTY;
        }

        try {
            String json = new String(Base64.getDecoder().decode(header), StandardCharsets.UTF_8);
            return LogicStateDeclaration.parse(json);
        } catch (IllegalArgumentException e) {
            // Anything unreadable is simply no declaration: the fail-safe applies, the
            // submission is never failed over its metadata.
            log.debug("[FormSubmissionPipeline] Undecodable logic state header, ignoring");
            return LogicStateDeclaration.EMPTY;
        }
    }

    private void validateRequired() throws SubmissionException {
        for (Map.Entry<String, FormDataParser.FieldInfo> entry : fieldMetadata.fieldInfos().entrySet()) {
            String fieldName = entry.getKey();
            FormDataParser.FieldInfo fieldInfo = entry.getValue();
            FormDataParser.FieldConstraints constraints = fieldInfo.constraints();

            if (constraints != null && constraints.required()) {
                if (logicEvaluator.isHidden(fieldName)) {
                    log.debug("[FormSubmissionPipeline] Skipping required validation for hidden field '{}'", fieldName);
                } else {
                    validateRequiredField(fieldName, fieldInfo);
                }
            }
        }
    }

    private void validateRequiredField(String fieldName, FormDataParser.FieldInfo fieldInfo)
            throws SubmissionException {
        if (fieldInfo.fileField()) {
            validateRequiredFileField(fieldName);
            return;
        }

        validateRequiredParameterField(fieldName);
    }

    private void validateRequiredFileField(String fieldName) throws SubmissionException {
        boolean hasFile = parsed.files().stream()
                .anyMatch(f -> fieldName.equals(f.fieldName()));
        if (hasFile) {
            return;
        }

        log.warn("[FormSubmissionPipeline] Required file field '{}' has no uploaded file.", fieldName);
        throw new SubmissionException(ErrorCode.FMDB_010,
                "Required file field '" + fieldName + "' has no uploaded file.");
    }

    private void validateRequiredParameterField(String fieldName) throws SubmissionException {
        List<String> values = parsed.parameters().get(fieldName);
        if (values != null && !values.isEmpty() && values.stream().anyMatch(value -> !value.isBlank())) {
            return;
        }

        log.warn("[FormSubmissionPipeline] Required field '{}' is missing or empty.", fieldName);
        throw new SubmissionException(ErrorCode.FMDB_010,
                "Required field '" + fieldName + "' is missing or empty.");
    }

    /**
     * The sensitive values an action receives, from what its {@link ContextualFormAction#sensitiveFieldsConsumed}
     * selects: every one for {@link SensitiveFields#all()}, none for {@link SensitiveFields#none()} or {@code null}.
     */
    static Map<String, List<String>> select(Map<String, List<String>> sensitive, SensitiveFields selection) {
        return selection != null && selection.selectsAll() ? sensitive : Map.of();
    }

    /**
     * Step 11b — the field actions whose refusal blocks, run again server-side. The pre-check the browser asked
     * for while the form was filled is a courtesy; this is the authority, and a browser that skipped the pre-check
     * meets the same actions here — the shared verdict cache making the honest browser's second run free. A field
     * the logic hides or the visitor left unanswered is skipped, as the required check skips it; a multi-valued
     * field is judged answer by answer, repeats removed before anything counts or runs them. The first
     * blocking refusal ends the submission with FMDB-015 and its message, which the response carries so that the
     * browser anchors it on the field. Warning-level actions do not run here: they warned — so a field whose actions
     * all warn is not judged at all, and nothing it carries is counted against the bound below. Without a dispatcher —
     * the field-action runtime not bound, a state the submit servlet's mandatory reference rules out in production —
     * the step warns that the checks did not run, which is not the same fact as a form without checks.
     *
     * <p>The work is decided before any of it is done: what will be judged is collected first, the bound is checked
     * over the whole submission, and only then does an action run. A field over the bound therefore costs no provider
     * call anywhere — a check in the loop would have billed whichever field the map happened to yield first.
     * (docs/architecture/field-actions.md)</p>
     *
     * <p>On a sensitive field only the actions that opt in ({@link FieldActionDispatcher#runnable}) judge the value,
     * and the logic skips them only on a measured verdict ({@link #hiddenFromTheFieldActions}).</p>
     */
    private void runFieldActions() throws SubmissionException {
        if (fieldMetadata.fieldActions().isEmpty()) {
            return;
        }
        if (fieldActionDispatcher == null) {
            // The form's identifier is the caller's own parameter and never reaches a log line; the count says
            // what was skipped without echoing anything the submitter wrote.
            log.warn("[FormSubmissionPipeline] The field actions of {} field(s) did not run: no field-action runtime is bound. The submission goes on unchecked.",
                    fieldMetadata.fieldActions().size());
            return;
        }
        Map<String, List<String>> judged = fieldsToJudge();
        verifyValueCount(judged);
        for (Map.Entry<String, List<String>> entry : judged.entrySet()) {
            String fieldName = entry.getKey();
            List<ResolvedFieldAction> actions = fieldMetadata.fieldActions().get(fieldName);
            for (String value : entry.getValue()) {
                FieldActionDispatcher.Outcome outcome = fieldActionDispatcher.run(
                        new FieldActionRequest(formId, fieldName, value, locale),
                        actions,
                        EnumSet.allOf(ResolvedFieldAction.Trigger.class),
                        true);
                if (outcome.blocked()) {
                    log.warn("[FormSubmissionPipeline] Field '{}' was refused by a field action.", fieldName);
                    throw new SubmissionException(ErrorCode.FMDB_015,
                            "Field '" + fieldName + "' was refused by a field action.", outcome.messages());
                }
            }
        }
    }

    /**
     * The values this step will judge, by field, in the order the metadata gives them: a field whose actions all
     * warn is left out — {@code blockingOnly} would skip every one of them anyway — and so is a field the logic
     * hides or the visitor left unanswered, as the required check leaves it out.
     */
    private Map<String, List<String>> fieldsToJudge() {
        Map<String, List<String>> judged = new LinkedHashMap<>();
        for (Map.Entry<String, List<ResolvedFieldAction>> entry : fieldMetadata.fieldActions().entrySet()) {
            String fieldName = entry.getKey();
            List<String> values = valuesToJudge(fieldName, entry.getValue());
            if (!values.isEmpty()) {
                judged.put(fieldName, values);
            }
        }
        return judged;
    }

    /**
     * The values of one field this step will judge: none when no action of the field blocks — {@code blockingOnly}
     * would skip every one of them anyway — and none when the logic hides the field or the visitor left it blank.
     */
    private List<String> valuesToJudge(String fieldName, List<ResolvedFieldAction> actions) {
        if (fieldActionDispatcher.runnable(actions).stream().noneMatch(ResolvedFieldAction::blocking)) {
            log.debug("[FormSubmissionPipeline] Skipping the field actions of '{}': none of them blocks", fieldName);
            return List.of();
        }
        List<String> values = answeredValues(fieldName);
        if (values.isEmpty() || hiddenFromTheFieldActions(fieldName)) {
            log.debug("[FormSubmissionPipeline] Skipping the field actions of '{}': unanswered or hidden", fieldName);
            return List.of();
        }
        return values;
    }

    /**
     * Whether the logic hides the field from this step, as it hides it from the required check. A sensitive field is
     * hidden only on a measured verdict, whose value step 10 already refused: a visitor forces the fail-safe verdict
     * by sending no logic state, and skipping the policy there would hand a consumer that opts in an unjudged secret.
     */
    private boolean hiddenFromTheFieldActions(String fieldName) {
        if (fieldMetadata.sensitiveFields().contains(fieldName)) {
            return logicEvaluator.visibility(fieldName) == ConditionalLogicEvaluator.Visibility.HIDDEN_MEASURED;
        }
        return logicEvaluator.isHidden(fieldName);
    }

    /**
     * The bound on the work one submission may ask for. A field name can be submitted any number of times — the
     * parser appends one entry per part and only the request size limits them — and each answer to judge may cost a
     * provider call. What is counted is the list about to be judged, repeats already removed, so the bound and the
     * work can never be counted differently. Over it the submission is refused whole, before anything runs, and the
     * response names the field, for the page that will show it — no client reads that entry yet.
     */
    private void verifyValueCount(Map<String, List<String>> judged) throws SubmissionException {
        int maxValues = fieldActionsConfig.getFieldActionSettings().maxValuesPerField();
        for (Map.Entry<String, List<String>> entry : judged.entrySet()) {
            int answers = entry.getValue().size();
            if (answers > maxValues) {
                String fieldName = entry.getKey();
                log.warn("[FormSubmissionPipeline] Field '{}' carries {} answers to judge, over the {} allowed.",
                        fieldName, answers, maxValues);
                throw new SubmissionException(ErrorCode.FMDB_017,
                        "Field '" + fieldName + "' carries " + answers + " answers to judge, over the "
                                + maxValues + " allowed (fieldActionMaxValuesPerField).",
                        List.of(new FieldActionMessage(FieldActionMessage.Level.ERROR,
                                FieldActionDispatcher.bundleText(TOO_MANY_VALUES_KEY, locale, TOO_MANY_VALUES_TEXT),
                                fieldName, null, null)));
            }
        }
    }

    /**
     * The values of the field this step judges: the non-blank ones, in order, with the repeats of one answer kept
     * once. A repeat is work with no result — the verdict cache keys on the trimmed value, so a second run would
     * answer the same — and this is the list the bound counts, so what is counted and what is done are one thing.
     * Answers that differ only by their edges are one answer here, and the value handed to an action is the one
     * the browser sent, not a trimmed copy of it.
     */
    private List<String> answeredValues(String fieldName) {
        List<String> values = parsed.parameters().get(fieldName);
        if (values == null) {
            return List.of();
        }
        Map<String, String> firstOfEachAnswer = new LinkedHashMap<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                firstOfEachAnswer.putIfAbsent(value.trim(), value);
            }
        }
        return List.copyOf(firstOfEachAnswer.values());
    }

    /**
     * Step 12. On a form that holds its uploads ({@code fmdbmix:quarantine}), who receives the uploads is decided
     * here, once, before the first action runs: no action of the request does, whatever its place in the list and
     * whatever its code. A submission with an upload goes to the hold service once the actions of the request ran, and
     * is refused before any action when no hold service is installed or when the hold takes no submission of the form.
     * A submission with no upload has nothing to hold: its actions after release run here, after the actions of the
     * request.
     */
    private void dispatchActions(HttpServletRequest req) throws SubmissionException {
        List<ResolvedAction> actions = actions();
        List<SubmittedFile> publicUploads = toSubmittedFiles(publicFiles());
        String siteKey = siteKeyOrNull();
        Channel visitor = new Channel(req, response, session, siteKey, false);
        if (!holdsUploads()) {
            runActions(actions, 0, uploadsOfTheActions(publicUploads), visitor, new Progress(0, actions.size(), NOT_RECORDED));
            return;
        }
        boolean held = !publicUploads.isEmpty();
        if (held && submissionHold == null) {
            throw new SubmissionException(ErrorCode.FMDB_018, "Form " + formId + " holds its uploads in quarantine and "
                    + "no hold service is installed: a submission with an upload is refused.");
        }
        if (held) {
            admit();
        }
        // read before the first action runs, for a held submission too: a list that the engine refuses is found
        // here, and not at the release of a submission that the visitor believes accepted
        List<ResolvedAction> deferred = deferredActions(false);
        int total = actions.size() + (held ? 0 : deferred.size());
        SubmissionOrigin origin = new SubmissionOrigin(req.getParameter(SubmissionOrigin.LANGUAGE_PARAMETER),
                req.getHeader(SubmissionOrigin.REFERER_HEADER), req.getHeader(SubmissionOrigin.TIME_ZONE_HEADER));
        runActions(actions, 0, List.of(), visitor, new Progress(0, total, NOT_RECORDED));
        if (held) {
            hold(new HeldSubmission(formId, siteKey, locale, publicParameters, sensitiveParameters, publicUploads, origin));
        } else {
            runActions(deferred, 0, List.of(), Channel.detached(origin, siteKey), new Progress(actions.size(), total, NOT_RECORDED));
        }
    }

    /**
     * Runs the actions after release of a released submission, from the action at index {@code from}, as step 12 runs
     * the actions of a request: the same dispatch, with the stand-ins of the request and of the response.
     */
    static void release(List<FormAction> formActions, JcrTemplateProvider jcrTemplateProvider, HeldSubmission submission,
                        int from, IntConsumer completed) throws SubmissionException {
        FormSubmissionPipeline pipeline = new FormSubmissionPipeline(formActions, jcrTemplateProvider, submission);
        List<ResolvedAction> deferred = pipeline.deferredActions(true);
        if (from < 0 || from > deferred.size()) {
            throw new SubmissionException(ErrorCode.FMDB_012, "No action after release has the index " + from
                    + " on form " + submission.formId() + ", whose list holds " + deferred.size() + ".");
        }
        pipeline.runActions(deferred, from, submission.files(), Channel.detached(submission.origin(), submission.siteKey()),
                new Progress(0, deferred.size(), completed));
    }

    /** Whether the form holds its uploads in quarantine: its switch, {@code fmdbmix:quarantine}, read once. */
    private boolean holdsUploads() throws SubmissionException {
        if (holdsUploads == null) {
            try {
                holdsUploads = formNode.isNodeType(FmdbMixin.QUARANTINE);
            } catch (RepositoryException e) {
                throw new SubmissionException(ErrorCode.FMDB_500, "Cannot read the quarantine switch of form: " + formId, e);
            }
        }
        return holdsUploads;
    }

    /**
     * Asks the hold service whether it takes a submission of the form, before any action runs: a form that no hold
     * takes is refused with nothing stored and nothing sent. The call carries no value, so its text is kept.
     */
    private void admit() throws SubmissionException {
        try {
            submissionHold.admit(formId);
        } catch (SubmissionHoldException e) {
            throw new SubmissionException(ErrorCode.FMDB_018,
                    "The hold service takes no submission of form " + formId + ": " + e.getMessage(), e);
        } catch (RuntimeException e) {
            throw new SubmissionException(ErrorCode.FMDB_018,
                    "The hold service could not say whether it takes a submission of form " + formId, e);
        }
    }

    /**
     * Hands the submission to the hold service. A failure refuses the submission, and its text is removed unless the
     * hold wrote it: the hold was handed every value, and a library may quote one in a message.
     */
    private void hold(HeldSubmission submission) throws SubmissionException {
        try {
            submissionHold.hold(submission);
        } catch (SubmissionHoldException e) {
            throw new SubmissionException(ErrorCode.FMDB_018,
                    "The hold service could not store the submission of form " + formId + ": " + e.getMessage(),
                    redacted(e, true));
        } catch (RuntimeException e) {
            throw new SubmissionException(ErrorCode.FMDB_018,
                    "The hold service could not store the submission of form " + formId + ": " + e.getClass().getName()
                            + " (message removed: the hold service held the values)",
                    redacted(e, false));
        }
    }

    /**
     * Runs the actions of a list from the index {@code from}, in order, each one in a system session of its own. The
     * first failure stops the run. The result of an action is kept for the browser, unless no browser waits for it.
     */
    private void runActions(List<ResolvedAction> actions, int from, List<SubmittedFile> files, Channel channel,
                            Progress progress) throws SubmissionException {
        int total = progress.total();
        for (int index = from; index < actions.size(); index++) {
            ResolvedAction action = actions.get(index);
            int executed = progress.offset() + index;
            String nodeType = action.nodeType();
            FormAction handler = handlerOf(nodeType);
            if (handler == null) {
                throw new SubmissionException(
                        ErrorCode.FMDB_008,
                        actionFailed(nodeType, executed, total) + "no handler is registered for this action type.",
                        executed,
                        total
                );
            }
            // set inside the action's session, before it runs, once its selection is known; read by the catches below
            AtomicBoolean held = new AtomicBoolean();
            try {
                FormActionResult result = jcrTemplateProvider.get().doExecuteWithSystemSessionAsUser(null, WORKSPACE_LIVE, locale,
                        systemSession -> executeAction(handler, action.id(), systemSession, channel, files, held));
                keepInstruction(result, nodeType, channel);
            } catch (WrappedFormActionException e) {
                throw actionFailure(nodeType, executed, total, e.getFormActionException(), held.get());
            } catch (RepositoryException e) {
                throw actionFailure(nodeType, executed, total, e, held.get());
            } catch (RuntimeException e) {
                throw runtimeActionFailure(nodeType, executed, total, e, held.get(), channel.detached());
            }
            checkpoint(progress, index, nodeType);
        }
    }

    /**
     * Tells the caller that the action at the index ran. A checkpoint that fails stops the run as an action does, with
     * the index of the next action as the place to resume from: the action ran, and a resume must not repeat it.
     */
    private static void checkpoint(Progress progress, int index, String nodeType) throws SubmissionException {
        try {
            progress.completed().accept(index);
        } catch (RuntimeException e) {
            int executed = progress.offset() + index + 1;
            throw new SubmissionException(ErrorCode.FMDB_008, "Action '" + nodeType + "' ran, and its checkpoint failed ("
                    + executed + "/" + progress.total() + " actions completed): " + e.getClass().getName(),
                    executed, progress.total(), redacted(e, false));
        }
    }

    /** Keeps what a contextual action told the browser, when a browser waits for it. */
    private void keepInstruction(FormActionResult result, String nodeType, Channel channel) {
        if (!channel.detached()) {
            keepFirstInstruction(result, nodeType);
        }
    }

    /** The handler registered for an action type, or {@code null} when no module registers one. */
    private FormAction handlerOf(String nodeType) {
        return formActions.stream()
                .filter(a -> nodeType.equals(a.getNodeType()))
                .findFirst()
                .orElse(null);
    }

    /**
     * The uploads the actions of a form receive when its quarantine switch is off, decided once, before the first
     * action runs: every public upload, or none when the operator made the quarantine mandatory
     * ({@code uploadsRequireQuarantine}).
     */
    private List<SubmittedFile> uploadsOfTheActions(List<SubmittedFile> publicUploads) {
        if (publicUploads.isEmpty() || !uploads.isUploadsRequireQuarantine()) {
            return publicUploads;
        }
        log.warn("[FormSubmissionPipeline] uploadsRequireQuarantine is set and the quarantine switch of form {} is off: "
                + "its uploads are handed to no action.", formNode.getPath());
        return List.of();
    }

    /** The failure of an action, redacted when it held sensitive values ({@link #redactedActionFailure}). */
    private SubmissionException actionFailure(String nodeType, int executed, int total, Throwable cause, boolean held) {
        return held
                ? redactedActionFailure(nodeType, executed, total, cause)
                : actionFailure(nodeType, executed, total, cause);
    }

    /**
     * The failure of an action that threw a runtime exception: the repository's read-only rejection is an action failure,
     * and so is any failure of an action that runs after release, whose caller needs the place of the action. Any
     * other is rethrown as it is, unless the action held sensitive values.
     */
    private SubmissionException runtimeActionFailure(String nodeType, int executed, int total, RuntimeException e,
                                                     boolean held, boolean detached) {
        if (detached || isReadOnlyRejection(e)) {
            return actionFailure(nodeType, executed, total, e, held);
        }
        if (!held) {
            throw e;
        }
        // The 500 FMDB-500 the servlet answers to the same exception rethrown, with a cause that keeps the stack
        // and drops the text: an action that held a secret may have thrown it in its message.
        return new SubmissionException(ErrorCode.FMDB_500,
                actionFailed(nodeType, executed, total) + REDACTED.formatted(e.getClass().getName()),
                redacted(e, false));
    }

    /**
     * Runs one action in the system session of the call: a contextual action is handed its context, with the sensitive
     * values its selection gives ({@link #select}), and answers a result; a plain action receives its five arguments —
     * the public values — and answers nothing. {@code held} is set before the action runs when it is handed sensitive
     * values, so that the dispatch knows a failure of the action may carry a secret.
     */
    private FormActionResult executeAction(FormAction handler, String actionId, JCRSessionWrapper systemSession,
                                           Channel channel, List<SubmittedFile> files,
                                           AtomicBoolean held) throws RepositoryException {
        JCRNodeWrapper actionNode = systemSession.getNodeByIdentifier(actionId);
        try {
            if (handler instanceof ContextualFormAction contextual) {
                Map<String, List<String>> sensitive = sensitiveParameters.isEmpty()
                        ? Map.of()
                        : select(sensitiveParameters, contextual.sensitiveFieldsConsumed(actionNode));
                held.set(!sensitive.isEmpty());
                return contextual.execute(contextFor(actionNode, systemSession, channel, files, sensitive));
            }
            handler.execute(actionNode, channel.request(), channel.session(), publicParameters, files);
            return FormActionResult.none();
        } catch (FormActionException e) {
            throw new WrappedFormActionException(e);
        }
    }

    /** The key of the form's site, or {@code null} when the form cannot say (the context then carries an empty key). */
    private String siteKeyOrNull() {
        try {
            return formNode.getResolveSite().getSiteKey();
        } catch (RepositoryException | RuntimeException e) {
            log.warn("[FormSubmissionPipeline] The site of the submitted form could not be resolved", e);
            return null;
        }
    }

    private FormActionContext contextFor(JCRNodeWrapper actionNode, JCRSessionWrapper systemSession,
                                         Channel channel, List<SubmittedFile> files,
                                         Map<String, List<String>> sensitive) throws RepositoryException {
        // the sensitive values reach only the action whose selection asks for them (step 9a)
        String siteKey = channel.siteKey();
        return new FormActionContext(actionNode, systemSession.getNodeByIdentifier(formId), channel.request(),
                channel.response(), channel.session(), locale, siteKey == null ? "" : siteKey, publicParameters, sensitive,
                files);
    }

    /**
     * Keeps what a contextual action told the browser: the first redirect, of either kind, and the first message win,
     * in list order. Each kind of redirect is held to its own rule, and a target the rule refuses is dropped with a
     * warning, never sent: a path must be a path of this server ({@link RedirectTargets#sameOriginPath}), whatever an
     * action computed, and a URL an absolute http(s) URL ({@link RedirectTargets#httpUrl}).
     */
    private void keepFirstInstruction(FormActionResult result, String nodeType) {
        if (result == null || result.isEmpty()) {
            return;
        }
        String path = browserInstruction.redirectPath();
        String url = browserInstruction.redirectUrl();
        if (path == null && url == null) {
            if (result.redirectPath() != null) {
                path = RedirectTargets.sameOriginPath(result.redirectPath()).orElse(null);
                if (path == null) {
                    log.warn("[FormSubmissionPipeline] Action '{}' asked for a redirect that is not a same-origin path: dropped.", nodeType);
                }
            } else if (result.redirectUrl() != null) {
                url = RedirectTargets.httpUrl(result.redirectUrl()).orElse(null);
                if (url == null) {
                    log.warn("[FormSubmissionPipeline] Action '{}' asked for a redirect to a URL that is not an absolute http(s) URL: dropped.", nodeType);
                }
            }
        }
        String message = browserInstruction.message();
        if (message == null && result.message() != null && !result.message().isBlank()) {
            message = result.message();
        }
        browserInstruction = new FormActionResult(path, url, message);
    }

    /**
     * The declarative mixin is a contract, not a proof: an action without
     * {@code fmdbmix:readOnlyCompatibleAction} whose form slipped past the render/submit
     * guards (mode switched mid-request, lying declaration) still hits the repository's
     * own read-only rejection. Detect it anywhere in the cause chain so the client gets
     * the maintenance code instead of a generic action failure.
     */
    private SubmissionException actionFailure(String nodeType, int executed, int total, Throwable cause) {
        ErrorCode code = isReadOnlyRejection(cause) ? ErrorCode.FMDB_014 : ErrorCode.FMDB_008;
        return new SubmissionException(code,
                actionFailed(nodeType, executed, total) + cause.getMessage(),
                executed, total, cause, actionHttpStatus(code, cause));
    }

    /** The start of an action failure's message: which action failed, and how many of the actions had completed. */
    private static String actionFailed(String nodeType, int executed, int total) {
        return "Action '" + nodeType + "' failed (" + executed + "/" + total + " actions completed): ";
    }

    /**
     * The failure of an action that held sensitive values: the code and the status {@link #actionFailure} gives, but a
     * library may have quoted the secret in a message, so the failure keeps the stack of each throwable of the chain
     * and drops its text ({@link #redacted}). A {@link FormActionException} keeps its own message, which the action
     * wrote and answers for ({@link ContextualFormAction#sensitiveFieldsConsumed}); only its causes lose their text.
     */
    private SubmissionException redactedActionFailure(String nodeType, int executed, int total, Throwable cause) {
        ErrorCode code = isReadOnlyRejection(cause) ? ErrorCode.FMDB_014 : ErrorCode.FMDB_008;
        boolean ownMessage = cause instanceof FormActionException;
        String reason = ownMessage ? cause.getMessage() : REDACTED.formatted(cause.getClass().getName());
        return new SubmissionException(code,
                actionFailed(nodeType, executed, total) + reason,
                executed, total, redacted(cause, ownMessage), actionHttpStatus(code, cause));
    }

    /**
     * The failure of an action that held sensitive values, as it may be logged: each throwable of the cause chain
     * becomes a {@link RedactedThrowable} that names its class and keeps its stack, its message removed.
     * {@code keepFirstMessage} keeps the message of the first one, a {@link FormActionException}'s. Suppressed
     * throwables are left out, their text with them.
     */
    static Throwable redacted(Throwable failure, boolean keepFirstMessage) {
        List<Throwable> chain = new ArrayList<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = failure; current != null && seen.add(current); current = current.getCause()) {
            chain.add(current);
        }
        Throwable redacted = null;
        for (int i = chain.size() - 1; i >= 0; i--) {
            Throwable original = chain.get(i);
            String text = i == 0 && keepFirstMessage
                    ? original.getClass().getName() + ": " + original.getMessage()
                    : REDACTED.formatted(original.getClass().getName());
            redacted = new RedactedThrowable(text, redacted, original.getStackTrace());
        }
        return redacted;
    }

    /**
     * The response status of an action failure. The exported SPI promises that the
     * status a FormActionException chose is forwarded to the client — a forward action's
     * 502 must not surface as a 422. Only sane error statuses are honoured (a stray 2xx
     * or 3xx would claim success over an error body), and the read-only rejection keeps
     * the maintenance code's own 503 whatever the action threw.
     */
    private static int actionHttpStatus(ErrorCode code, Throwable cause) {
        if (code != ErrorCode.FMDB_008 || !(cause instanceof FormActionException actionException)) {
            return 0;
        }

        int status = actionException.getHttpStatus();
        return status >= 400 && status <= 599 ? status : 0;
    }

    private static boolean isReadOnlyRejection(Throwable t) {
        for (Throwable current = t; current != null; current = current.getCause()) {
            if (current instanceof ReadOnlyModeException) {
                return true;
            }
        }
        return false;
    }

    /**
     * The uploads an action may receive, before {@link #uploadsOfTheActions} says whether the actions do: every
     * parsed file but those of a sensitive field. A sensitive type is never a
     * file field, and the collector warns about a type that declares both. Should such a field still send a file, the
     * sensitive marker wins: the upload reaches no action, not even one that opts in to the sensitive values.
     */
    private List<FormDataParser.FormFile> publicFiles() {
        Set<String> sensitive = fieldMetadata.sensitiveFields();
        if (sensitive.isEmpty()) {
            return parsed.files();
        }
        return parsed.files().stream().filter(file -> !sensitive.contains(file.fieldName())).toList();
    }

    private static List<SubmittedFile> toSubmittedFiles(List<FormDataParser.FormFile> parsedFiles) {
        List<SubmittedFile> submittedFiles = new ArrayList<>(parsedFiles.size());
        for (FormDataParser.FormFile file : parsedFiles) {
            submittedFiles.add(new SubmittedFile(
                    file.fieldName(),
                    file.originalName(),
                    file.mimeType(),
                    file.data()
            ));
        }
        return List.copyOf(submittedFiles);
    }

    private List<ResolvedAction> actions() throws SubmissionException {
        if (resolvedActions == null) {
            resolvedActions = resolveActionNodes();
        }
        return resolvedActions;
    }

    /**
     * The actions after release of the form, the nodes of its {@code deferredActions} list. A node whose type does not
     * declare {@code fmdbmix:deferrableAction} refuses the list: the repository refuses to create one there, so such a
     * node says that the list was written around the repository.
     *
     * @param listRequired whether a form with no such list refuses the run. True at release: the switch of the form
     *                     was turned off since the submission was held, and a run of no action would read as a
     *                     release that delivered
     */
    private List<ResolvedAction> deferredActions(boolean listRequired) throws SubmissionException {
        if (resolvedDeferredActions == null) {
            resolvedDeferredActions = resolveActionNodes(FmdbNodeName.DEFERRED_ACTIONS, FmdbMixin.DEFERRABLE_ACTION, listRequired);
        }
        return resolvedDeferredActions;
    }

    private List<ResolvedAction> resolveActionNodes() throws SubmissionException {
        return resolveActionNodes(FmdbNodeName.ACTIONS, null, false);
    }

    /**
     * The nodes of a list of the form, in order.
     *
     * @param requiredMixin the mixin each node of the list declares, or {@code null} when the list asks for none
     * @param listRequired  whether a form with no such list refuses the read; otherwise it reads as an empty list
     */
    private List<ResolvedAction> resolveActionNodes(String listName, String requiredMixin, boolean listRequired)
            throws SubmissionException {
        List<ResolvedAction> result = new ArrayList<>();
        AtomicReference<String> refused = new AtomicReference<>();
        try {
            jcrTemplateProvider.get().doExecuteWithSystemSessionAsUser(null, WORKSPACE_LIVE, locale, systemSession -> {
                JCRNodeWrapper systemFormNode = systemSession.getNodeByIdentifier(formId);
                if (!systemFormNode.hasNode(listName)) {
                    if (listRequired) {
                        refused.set("Form " + formId + " has no '" + listName + "' list: its quarantine switch was "
                                + "turned off, and no action after release can run.");
                    }
                    return null;
                }

                result.addAll(readActionList(systemFormNode.getNode(listName), listName, requiredMixin, refused));
                return null;
            });
        } catch (RepositoryException e) {
            throw new SubmissionException(ErrorCode.FMDB_012,
                    "Could not read action list for form: " + formId,
                    e);
        }
        if (refused.get() != null) {
            throw new SubmissionException(ErrorCode.FMDB_012, refused.get());
        }
        return result;
    }

    /**
     * The actions of one list node, in order.
     *
     * @param refused set to the reason of the first node whose type does not declare {@code requiredMixin}
     */
    private List<ResolvedAction> readActionList(JCRNodeWrapper listNode, String listName, String requiredMixin,
                                                AtomicReference<String> refused) throws RepositoryException {
        List<ResolvedAction> actions = new ArrayList<>();
        NodeIterator it = listNode.getNodes();
        while (it.hasNext()) {
            if (it.nextNode() instanceof JCRNodeWrapper w) {
                if (requiredMixin != null && !w.isNodeType(requiredMixin)) {
                    refused.compareAndSet(null, "The list '" + listName + "' of form " + formId + " holds an action "
                            + "of type '" + w.getPrimaryNodeTypeName() + "', which does not declare " + requiredMixin + ".");
                }
                actions.add(new ResolvedAction(
                        w.getIdentifier(),
                        w.getPath(),
                        w.getPrimaryNodeTypeName(),
                        w.isNodeType(FmdbMixin.READ_ONLY_COMPATIBLE_ACTION)
                ));
            }
        }
        return actions;
    }

    // --- Internal types ---

    record ResolvedAction(String id, String path, String nodeType, boolean readOnlyCompatible) {}

    /** The checkpoint of a run that nobody resumes. */
    private static final IntConsumer NOT_RECORDED = index -> { };

    /**
     * Where a run of a list stands among the actions of the submission.
     *
     * @param offset    the number of actions that ran before the list
     * @param total     the number of actions of the submission
     * @param completed called with the index of each action of the list once it ran
     */
    private record Progress(int offset, int total, IntConsumer completed) {}

    /**
     * What an action is handed beside the values: the request, the response and the session of the visitor, or, after
     * release, the stand-ins of the first two and no session.
     */
    private record Channel(HttpServletRequest request, HttpServletResponse response, JCRSessionWrapper session,
                           String siteKey, boolean detached) {
        static Channel detached(SubmissionOrigin origin, String siteKey) {
            return new Channel(DetachedRequest.request(origin), DetachedRequest.response(), null, siteKey, true);
        }
    }

    /** A throwable of a failure that may carry a secret, as it is logged: its class name and its stack, never its text. */
    static final class RedactedThrowable extends Exception {
        RedactedThrowable(String text, Throwable cause, StackTraceElement[] stackTrace) {
            super(text, cause, false, true);
            setStackTrace(stackTrace);
        }
    }

    private static final class WrappedFormActionException extends RuntimeException {
        private final FormActionException formActionException;

        private WrappedFormActionException(FormActionException formActionException) {
            super(formActionException);
            this.formActionException = formActionException;
        }

        private FormActionException getFormActionException() {
            return formActionException;
        }
    }
}
