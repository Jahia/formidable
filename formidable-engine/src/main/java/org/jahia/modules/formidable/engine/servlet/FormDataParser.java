package org.jahia.modules.formidable.engine.servlet;

import org.apache.commons.fileupload.FileItemIterator;
import org.apache.commons.fileupload.FileItemStream;
import org.apache.commons.fileupload.FileUploadBase.FileSizeLimitExceededException;
import org.apache.commons.fileupload.FileUploadBase.SizeLimitExceededException;
import org.apache.commons.fileupload.FileUploadException;
import org.apache.commons.fileupload.InvalidFileNameException;
import org.apache.commons.fileupload.servlet.ServletFileUpload;
import org.apache.commons.fileupload.util.Streams;
import org.apache.commons.io.FilenameUtils;
import org.jahia.modules.formidable.engine.config.uploads.UploadsConfigService;
import org.jahia.modules.formidable.engine.files.AllowedTypes;
import org.jahia.modules.formidable.engine.files.FileFieldLimits;
import org.jahia.services.content.JCRContentUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Parses multipart/form-data from an HttpServletRequest, applying security controls:
 *
 *   1. Content-Type validation (must be multipart/form-data)
 *   2. Request and per-file size limits (from config), each refused with its own failure type; every part counted at
 *      its header, the request refused past the part count limit; the files of the declared file fields counted as
 *      they come, the request refused past the file count limit; each file field's own limits, the lower of its
 *      settings and the server's ({@link FileFieldLimits}), on its size and its count
 *   3. Field whitelist — undeclared fields skipped before any read, unless a part declares a size over the file
 *      limit, which commons-fileupload refuses first
 *   4. Text field validation — choice match, format (email/date/color), constraints (required/min/max/length/pattern)
 *   5. Filename sanitization (path components removed; JCR-reserved characters normalized)
 *   6. MIME type detection via Apache Tika, from the content alone; a field that accepts any file keeps Tika's
 *      reading of the content with the name
 *   7. File type check — the content and the last extension must both match the field's 'accept' restricted to the
 *      configuration's allowed types, or all of them when the field declares none; no type at all refuses every
 *      file ({@link AllowedTypes#checkUpload})
 *
 * Plain-text fields are validated on input and preserved as submitted. XSS protection is
 * enforced by escaping at each output sink (see {@link FieldEscaper}), never by mutating input.
 */
public class FormDataParser {

    private static final Logger log = LoggerFactory.getLogger(FormDataParser.class);
    private static final String BROKEN_STREAM = "Failed to parse multipart request while reading submitted fields and files.";
    /** The largest array the JVM allocates: a file is held in memory, so no limit reads past it. */
    private static final int MAX_ARRAY_SIZE = Integer.MAX_VALUE - 8;

    /**
     * Server-side constraints for a single form field, collected from JCR before parsing.
     * Values of -1 (numeric) or null (string) mean "not set — skip this check".
     *
     * @param required   field must be present and non-blank
     * @param minLength  minimum character count (-1 = unconstrained)
     * @param maxLength  maximum character count (-1 = unconstrained)
     * @param pattern    full-match regex (like HTML pattern attribute); null = unconstrained
     * @param minDate    ISO-8601 lower bound for date/datetime-local fields; null = unconstrained
     * @param maxDate    ISO-8601 upper bound for date/datetime-local fields; null = unconstrained
     * @param minNumber  numeric lower bound for number fields; null = unconstrained
     * @param maxNumber  numeric upper bound for number fields; null = unconstrained
     */
    public record FieldConstraints(
            boolean required,
            long minLength,
            long maxLength,
            String pattern,
            String minDate,
            String maxDate,
            Double minNumber,
            Double maxNumber
    ) {
        public FieldConstraints(
                boolean required, long minLength, long maxLength,
                String pattern, String minDate, String maxDate
        ) {
            this(required, minLength, maxLength, pattern, minDate, maxDate, null, null);
        }
    }

    /**
     * Shared per-field metadata used by the parser and collected upstream from JCR.
     *
     * @param nodeType            JCR primary node type (e.g. "fmdb:inputEmail")
     * @param nonSubmittable      true when the node must never be accepted from submitted form data
     * @param choiceField         true when submitted text values must match a declared choice set
     * @param fileField           true when this field accepts uploaded files rather than plain text
     * @param emailField          true when the submitted text value must match the email validator
     * @param dateField           true when the submitted text value must match yyyy-MM-dd
     * @param datetimeLocalField  true when the submitted text value must match HTML datetime-local
     * @param colorField          true when the submitted text value must match #RRGGBB
     * @param numberField         true when the submitted text value must be a finite number
     * @param booleanField        true when the submitted text value must be "true" or "false"
     * @param allowedChoices      allowed submitted values for choice/radio/select fields
     * @param choicesUnresolvable true when the field's options source could not deliver at
     *                            collection time: a non-empty submitted value cannot be
     *                            verified and must be rejected (D11)
     * @param acceptTypes         the file field's accept tokens as stored, read at parse time against the
     *                            configuration's allowed types ({@link AllowedTypes#forField})
     * @param constraints         server-side constraints collected from JCR
     * @param fileLimits          the file field's own upload limits, read at parse time against the server's
     *                            ({@link FileFieldLimits}); {@link FileFieldLimits#NONE} for any other field
     */
    public record FieldInfo(
            String nodeType,
            boolean nonSubmittable,
            boolean choiceField,
            boolean fileField,
            boolean emailField,
            boolean dateField,
            boolean datetimeLocalField,
            boolean colorField,
            boolean numberField,
            boolean booleanField,
            Set<String> allowedChoices,
            boolean choicesUnresolvable,
            Set<String> acceptTypes,
            FieldConstraints constraints,
            FileFieldLimits fileLimits
    ) {
        public FieldInfo {
            allowedChoices = allowedChoices == null ? Set.of() : Set.copyOf(allowedChoices);
            acceptTypes = acceptTypes == null ? Set.of() : Set.copyOf(acceptTypes);
            fileLimits = fileLimits == null ? FileFieldLimits.NONE : fileLimits;
        }

        /** A field with no upload limit of its own. */
        public FieldInfo(
                String nodeType, boolean nonSubmittable, boolean choiceField, boolean fileField,
                boolean emailField, boolean dateField, boolean datetimeLocalField, boolean colorField,
                boolean numberField, boolean booleanField, Set<String> allowedChoices, boolean choicesUnresolvable,
                Set<String> acceptTypes, FieldConstraints constraints
        ) {
            this(nodeType, nonSubmittable, choiceField, fileField, emailField, dateField,
                    datetimeLocalField, colorField, numberField, booleanField,
                    allowedChoices, choicesUnresolvable, acceptTypes, constraints, FileFieldLimits.NONE);
        }

        public FieldInfo(
                String nodeType, boolean nonSubmittable, boolean choiceField, boolean fileField,
                boolean emailField, boolean dateField, boolean datetimeLocalField, boolean colorField,
                boolean numberField, boolean booleanField,
                Set<String> allowedChoices, Set<String> acceptTypes, FieldConstraints constraints
        ) {
            this(nodeType, nonSubmittable, choiceField, fileField, emailField, dateField,
                    datetimeLocalField, colorField, numberField, booleanField,
                    allowedChoices, false, acceptTypes, constraints);
        }

        public FieldInfo(
                String nodeType, boolean nonSubmittable, boolean choiceField, boolean fileField,
                boolean emailField, boolean dateField, boolean datetimeLocalField, boolean colorField,
                Set<String> allowedChoices, Set<String> acceptTypes, FieldConstraints constraints
        ) {
            this(nodeType, nonSubmittable, choiceField, fileField, emailField, dateField,
                    datetimeLocalField, colorField, false, false, allowedChoices, false, acceptTypes, constraints);
        }

        /** This field with the given upload limits of its own. */
        public FieldInfo withFileLimits(FileFieldLimits limits) {
            return new FieldInfo(nodeType, nonSubmittable, choiceField, fileField, emailField, dateField,
                    datetimeLocalField, colorField, numberField, booleanField, allowedChoices, choicesUnresolvable,
                    acceptTypes, constraints, limits);
        }
    }

    /**
     * All per-field JCR-derived metadata needed for parsing and validation.
     *
     * @param fieldInfos fieldName → all parser-relevant field metadata
     */
    public record FieldMetadata(
            Map<String, FieldInfo> fieldInfos
    ) {
        public FieldMetadata {
            fieldInfos = fieldInfos == null ? Map.of() : Map.copyOf(fieldInfos);
        }

        public Set<String> allowedNames() {
            return fieldInfos.keySet();
        }

        public FieldInfo field(String fieldName) {
            return fieldInfos.get(fieldName);
        }

        public Set<String> allowedChoices(String fieldName) {
            FieldInfo fieldInfo = field(fieldName);
            return fieldInfo != null ? fieldInfo.allowedChoices() : Set.of();
        }

        public boolean choicesUnresolvable(String fieldName) {
            FieldInfo fieldInfo = field(fieldName);
            return fieldInfo != null && fieldInfo.choicesUnresolvable();
        }

        public Set<String> acceptTypes(String fieldName) {
            FieldInfo fieldInfo = field(fieldName);
            return fieldInfo != null ? fieldInfo.acceptTypes() : Set.of();
        }

        public FieldConstraints constraints(String fieldName) {
            FieldInfo fieldInfo = field(fieldName);
            return fieldInfo != null ? fieldInfo.constraints() : null;
        }

        /** A field's own upload limits; {@link FileFieldLimits#NONE} for a field the form does not declare. */
        public FileFieldLimits fileLimits(String fieldName) {
            FieldInfo fieldInfo = field(fieldName);
            return fieldInfo != null ? fieldInfo.fileLimits() : FileFieldLimits.NONE;
        }
    }

    /**
     * Parsed representation of a single uploaded file.
     *
     * @param fieldName    the form field name
     * @param originalName sanitized original filename
     * @param mimeType     the MIME type the type check settled on ({@link AllowedTypes#checkUpload})
     * @param data         file bytes
     */
    public record FormFile(
            String fieldName,
            String originalName,
            String mimeType,
            byte[] data
    ) {
        public FormFile {
            data = data == null ? new byte[0] : data.clone();
        }

        @Override
        public byte[] data() {
            return data.clone();
        }

        /** File size in bytes, without cloning the array the way {@link #data()} must. */
        public int size() {
            return data.length;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof FormFile that)) {
                return false;
            }
            return Objects.equals(fieldName, that.fieldName)
                    && Objects.equals(originalName, that.originalName)
                    && Objects.equals(mimeType, that.mimeType)
                    && Arrays.equals(data, that.data);
        }

        @Override
        public int hashCode() {
            int result = Objects.hash(fieldName, originalName, mimeType);
            result = 31 * result + Arrays.hashCode(data);
            return result;
        }

        @Override
        public String toString() {
            return "FormFile[fieldName=" + fieldName
                    + ", originalName=" + originalName
                    + ", mimeType=" + mimeType
                    + ", data=<" + data.length + " bytes>]";
        }
    }

    /**
     * Result of a full multipart parse: both text parameters and uploaded files.
     */
    public record ParseResult(
            Map<String, List<String>> parameters,
            List<FormFile> files
    ) {}

    public static class ParseException extends Exception {
        public enum FailureType {
            VALIDATION,
            /** The stream is broken or unreadable: no limit is involved. */
            TECHNICAL,
            CONFIGURATION,
            FILE_TOO_LARGE,
            REQUEST_TOO_LARGE,
            TOO_MANY_FILES_IN_FIELD,
            TOO_MANY_FILES_IN_REQUEST,
            TOO_MANY_PARTS
        }

        private final FailureType failureType;
        private final transient UploadRefusal upload;

        public ParseException(String message, FailureType failureType) {
            this(message, failureType, (UploadRefusal) null);
        }

        public ParseException(String message, FailureType failureType, Throwable cause) {
            this(message, failureType, null, cause);
        }

        /** An upload refusal, with what the response names for the browser. */
        public ParseException(String message, FailureType failureType, UploadRefusal upload) {
            this(message, failureType, upload, null);
        }

        /** An upload refusal, with what the response names for the browser and the failure it was read from. */
        public ParseException(String message, FailureType failureType, UploadRefusal upload, Throwable cause) {
            super(message, cause);
            this.failureType = failureType;
            this.upload = upload;
        }

        public FailureType failureType() {
            return failureType;
        }

        /** What the response names for the browser; null when the refusal is no upload's. */
        public UploadRefusal upload() {
            return upload;
        }
    }

    /**
     * The parts of a request, each at its header, and its files, counted while the stream is read: in all, and per
     * field. A file part with a name is
     * counted before its content is read, so that the file past a limit is never read; a part with no name is counted
     * at its first byte, and is no file when it has none.
     */
    static final class FileCounts {
        private final Map<String, Integer> perField = new HashMap<>();
        private int total;
        private int parts;

        void add(String field) {
            total++;
            perField.merge(field, 1, Integer::sum);
        }

        void addPart() {
            parts++;
        }

        int parts() {
            return parts;
        }

        int total() {
            return total;
        }

        int inField(String field) {
            return perField.getOrDefault(field, 0);
        }
    }


    /**
     * Parses the full multipart request: both text fields and file parts.
     * Use this from a servlet that is the first consumer of the request stream.
     *
     * @param req           the HTTP request (stream not yet consumed)
     * @param config        Formidable global config (size limits, fallback MIME allowlist)
     * @param fieldMetadata per-field JCR metadata (whitelist, types, choices, accept types, constraints)
     * @return ParseResult containing all text parameters and validated file entries
     * @throws ParseException if any security or validation check fails
     */
    public static ParseResult parseAll(
            HttpServletRequest req,
            UploadsConfigService config,
            FieldMetadata fieldMetadata
    ) throws ParseException {
        return parseAll(req, config, fieldMetadata, FormDataParser::sanitizeFilename);
    }

    /**
     * {@link #parseAll(HttpServletRequest, UploadsConfigService, FieldMetadata)} with the file name sanitiser given — the
     * tests' seam: Jahia's JCRContentUtils, which the real one calls, needs a Jahia runtime to initialise.
     */
    static ParseResult parseAll(
            HttpServletRequest req,
            UploadsConfigService config,
            FieldMetadata fieldMetadata,
            UnaryOperator<String> nameSanitizer
    ) throws ParseException {

        if (!ServletFileUpload.isMultipartContent(req)) {
            return new ParseResult(new HashMap<>(), List.of());
        }

        Map<String, List<String>> parameters = new HashMap<>();
        List<FormFile> files = new ArrayList<>();
        PartContext context = new PartContext(fieldMetadata, config, new FileCounts(), nameSanitizer);

        try {
            // No setFileCountMax: commons-fileupload checks it in parseRequest only, never in the streaming API this
            // parser reads with, so the parts are counted here (FileCounts).
            ServletFileUpload upload = new ServletFileUpload();
            upload.setFileSizeMax(config.getUploadMaxFileSizeBytes());
            upload.setSizeMax(config.getUploadMaxRequestSizeBytes());
            FileItemIterator iterator = fromStream(() -> upload.getItemIterator(req));
            while (Boolean.TRUE.equals(fromStream(iterator::hasNext))) {
                FileItemStream item = fromStream(iterator::next);
                countPart(context);
                parsePart(item, context, parameters, files);
            }
        } catch (FileUploadException | IOException e) {
            throw readFailure(e, null, fieldMetadata, config);
        } catch (InvalidFileNameException e) {
            throw brokenStream(e);
        }

        return new ParseResult(parameters, files);
    }

    /** A call to commons-fileupload that reads the multipart stream: creating the iterator, or moving it to a part. */
    @FunctionalInterface
    private interface StreamStep<T> {
        T run() throws FileUploadException, IOException;
    }

    /**
     * A call to the iterator, which fails with a runtime exception on some bodies a client can send, such as a nested
     * multipart part with no boundary: that is a broken stream, never a fault of the server.
     */
    private static <T> T fromStream(StreamStep<T> step) throws FileUploadException, IOException, ParseException {
        try {
            return step.run();
        } catch (RuntimeException e) {
            throw brokenStream(e);
        }
    }

    /** A broken stream that the client sent; the message names the kind of failure, which the log keeps. */
    private static ParseException brokenStream(RuntimeException failure) {
        return new ParseException(BROKEN_STREAM + " (" + failure.getClass().getSimpleName() + ")",
                ParseException.FailureType.TECHNICAL, failure);
    }

    /** What one part is read against: the form's fields, the limits, the files counted so far, the name sanitiser. */
    private record PartContext(FieldMetadata fieldMetadata, UploadsConfigService config, FileCounts counts,
                               UnaryOperator<String> nameSanitizer) {}

    /**
     * A read that failed, as the refusal it stands for. commons-fileupload reports a size limit as the cause of an
     * {@link IOException} thrown by the stream of a part, or as itself when the iterator moves to the next part; either
     * way the cause names the limit. Anything else is a broken stream. The iterator refuses a part that declares a size
     * over the limit before the whitelist reads its name, so a name the form does not declare is named nowhere.
     *
     * @param field the declared file field whose part was read; null for a text part, or between parts
     */
    static ParseException readFailure(Exception failure, String field, FieldMetadata fieldMetadata,
                                      UploadsConfigService config) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof FileSizeLimitExceededException tooLarge) {
                String name = field != null ? field : declared(tooLarge.getFieldName(), fieldMetadata);
                // commons-fileupload stops a part at the server's limit only: the field's effective limit then, as
                // the field has none lower
                return partTooLarge(name, tooLarge, config.getUploadMaxFileSizeBytes(), failure);
            }
            if (cause instanceof SizeLimitExceededException) {
                return requestTooLarge(field, config.getUploadMaxRequestSizeBytes(), failure);
            }
        }
        return new ParseException(
                field != null
                        ? "Failed to read uploaded file part for field '" + field + "' from multipart request."
                        : BROKEN_STREAM,
                ParseException.FailureType.TECHNICAL,
                failure
        );
    }

    /**
     * A file of a declared field over the field's own size limit, lower than the server's: the log line names the
     * field and the limit, never the file.
     */
    private static ParseException fileTooLarge(String field, String sentName, long limit) {
        return new ParseException(fieldMessage(field, "a file exceeds the field's size limit of " + limit + " bytes."),
                ParseException.FailureType.FILE_TOO_LARGE, UploadRefusal.fileTooLarge(field, sentName, limit));
    }

    /** A part over the size limit, of a declared field or of none: the file is named only with its field. */
    private static ParseException partTooLarge(String field, FileSizeLimitExceededException tooLarge, long limit,
                                               Exception failure) {
        String fileName = field != null ? baseName(tooLarge.getFileName()) : null;
        return new ParseException(fieldMessage(field, "a part exceeds the size limit of " + limit + " bytes."),
                ParseException.FailureType.FILE_TOO_LARGE, UploadRefusal.fileTooLarge(field, fileName, limit), failure);
    }

    private static ParseException requestTooLarge(String field, long limit, Exception failure) {
        return new ParseException("The request exceeds the request limit of " + limit + " bytes"
                + (field != null ? ", while field '" + field + "' was read." : "."),
                ParseException.FailureType.REQUEST_TOO_LARGE, UploadRefusal.requestTooLarge(limit), failure);
    }

    /** The name when the form declares it; null otherwise. */
    private static String declared(String name, FieldMetadata fieldMetadata) {
        return name != null && fieldMetadata.allowedNames().contains(name) ? name : null;
    }

    /** The message of a refusal, prefixed with the declared field it is about. */
    private static String fieldMessage(String field, String text) {
        return field == null ? "A part of no declared field: " + text : "Field '" + field + "': " + text;
    }

    /**
     * A file name as the visitor sent it, without the directory an old browser prefixes; null for a name that
     * commons-io refuses, such as one holding a NUL character.
     */
    private static String baseName(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return FilenameUtils.getName(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean isFileField(String fieldName, FieldMetadata meta) {
        FieldInfo fieldInfo = meta.field(fieldName);
        return fieldInfo != null && fieldInfo.fileField();
    }

    private static void validateTextField(String fieldName, String value, FieldMetadata meta)
            throws ParseException {
        FieldValidator.validateTextField(fieldName, value, meta);
    }

    /**
     * One multipart part. Whitelist check first: fields not declared on the form node
     * are discarded without reading their content (the iterator advances past them
     * automatically), and the whitelist FAILS CLOSED — an empty one (a form with no
     * submittable field) discards every part, otherwise anything posted would skip
     * validation entirely and save2jcr would persist it through fmdb:submissionData's
     * residual properties. The part kind must then match the field kind: a text part
     * under a file field's name would bypass that field's files-only contract, and a
     * file part under a text field's name would bypass every text check — choice
     * allowlist included — and land in the file store of a form that declares no file
     * field at all.
     */
    private static void parsePart(FileItemStream item, PartContext context,
            Map<String, List<String>> parameters, List<FormFile> files) throws ParseException, IOException {
        FieldMetadata fieldMetadata = context.fieldMetadata();
        if (!fieldMetadata.allowedNames().contains(item.getFieldName())) {
            log.debug("[FormDataParser] Skipping undeclared field: {}", item.getFieldName());
            return;
        }

        if (!item.isFormField()) {
            if (!isFileField(item.getFieldName(), fieldMetadata)) {
                throw new ParseException(fieldMessage(item.getFieldName(), "unexpected file upload."),
                        ParseException.FailureType.VALIDATION);
            }

            // a part with no name is counted at its first byte (parseFilePart): a field left empty sends none
            if (!hasNoName(item)) {
                countFile(item.getFieldName(), context);
            }
            FormFile file = parseFilePart(item, fieldMetadata.acceptTypes(item.getFieldName()), context);
            if (file != null) {
                files.add(file);
            }

            return;
        }

        if (isFileField(item.getFieldName(), fieldMetadata)) {
            throw new ParseException(fieldMessage(item.getFieldName(), "expected a file, got a text value."),
                    ParseException.FailureType.VALIDATION);
        }

        String value;
        try (InputStream inputStream = item.openStream()) {
            value = Streams.asString(inputStream, StandardCharsets.UTF_8.name());
        }
        validateTextField(item.getFieldName(), value, fieldMetadata);
        parameters.computeIfAbsent(item.getFieldName(), k -> new ArrayList<>()).add(value);
    }

    private static boolean hasNoName(FileItemStream item) {
        return item.getName() == null || item.getName().isBlank();
    }

    /**
     * Counts one part of the request at its header, whatever its kind and its field, before the whitelist and any
     * read; refuses the request once it carries more parts than {@code uploadMaxPartCount}.
     */
    private static void countPart(PartContext context) throws ParseException {
        FileCounts counts = context.counts();
        counts.addPart();
        int limit = context.config().getUploadMaxPartCount();
        if (counts.parts() > limit) {
            throw new ParseException("The request carries more than " + limit + " parts, the request limit.",
                    ParseException.FailureType.TOO_MANY_PARTS, UploadRefusal.tooManyParts(limit));
        }
    }

    /**
     * Counts one file of a field. Refuses the request once it carries more files than {@code uploadMaxFileCount}, then
     * once the field carries more than its effective limit ({@link FileFieldLimits}): the request limit first, so a
     * field without a lower limit of its own is never refused for the request's count.
     */
    private static void countFile(String field, PartContext context) throws ParseException {
        FileCounts counts = context.counts();
        counts.add(field);
        int limit = context.config().getUploadMaxFileCount();
        if (counts.total() > limit) {
            throw new ParseException("The request carries more than " + limit + " files, the request limit; field '"
                    + field + "' carries the one past it.",
                    ParseException.FailureType.TOO_MANY_FILES_IN_REQUEST, UploadRefusal.tooManyFiles(null, limit));
        }
        int fieldLimit = context.fieldMetadata().fileLimits(field).maxFiles(limit);
        if (counts.inField(field) > fieldLimit) {
            throw new ParseException("Field '" + field + "' carries more than " + fieldLimit + " files, its limit.",
                    ParseException.FailureType.TOO_MANY_FILES_IN_FIELD, UploadRefusal.tooManyFiles(field, fieldLimit));
        }
    }

    private static FormFile parseFilePart(
            FileItemStream item,
            Set<String> fieldAllowedTypes,
            PartContext context
    ) throws ParseException {
        UploadsConfigService config = context.config();
        String fieldName     = item.getFieldName();
        String sanitizedName = context.nameSanitizer().apply(item.getName());

        // the field's own limit, read here; commons-fileupload stops a part at the server's limit, the higher one
        long limit = Math.min(MAX_ARRAY_SIZE - 1L,
                context.fieldMetadata().fileLimits(fieldName).maxFileSizeBytes(config.getUploadMaxFileSizeBytes()));
        byte[] data;
        try (InputStream in = item.openStream()) {
            int first = in.read();
            if (first < 0) {
                log.debug("[FormDataParser] Skipping empty uploaded file part");
                return null;
            }
            if (hasNoName(item)) {
                countFile(fieldName, context);
            }
            byte[] rest = in.readNBytes((int) limit);
            data = new byte[rest.length + 1];
            data[0] = (byte) first;
            System.arraycopy(rest, 0, data, 1, rest.length);
        } catch (IOException e) {
            throw readFailure(e, fieldName, context.fieldMetadata(), config);
        }
        if (data.length > limit) {
            throw fileTooLarge(fieldName, baseName(item.getName()), limit);
        }

        String detectedMime = checkAllowedType(data, baseName(item.getName()), fieldAllowedTypes,
                config.getUploadAllowedTypes(), fieldName);

        log.debug("[FormDataParser] Accepted uploaded file part (size={} bytes)", data.length);
        return new FormFile(fieldName, sanitizedName, detectedMime, data);
    }

    /**
     * Step 7: the file's content and its last extension must both match the types the field accepts — its accept
     * values within the configuration's allowed types, or all of them when it declares none; none at all refuses the
     * file ({@link AllowedTypes#forField}). {@link AllowedTypes#checkUpload} gives the rule and the reason of a refusal.
     * The message, which the servlet logs, names the declared field, never the file's name, which the visitor chose.
     *
     * @param sentName the file's name as sent, without a directory: read for its extension, as the browser reads it,
     *                 and named in the response
     * @return the file's type, stored as its MIME type
     */
    static String checkAllowedType(byte[] data, String sentName, Set<String> fieldAllowedTypes,
                                   Set<String> configuredTypes, String field) throws ParseException {
        Set<String> allowed = AllowedTypes.forField(fieldAllowedTypes, configuredTypes, null);
        AllowedTypes.Verdict verdict = AllowedTypes.checkUpload(data, sentName, allowed);
        if (verdict.refusal() != null) {
            throw new ParseException(fieldMessage(field, "a file is refused, " + verdict.refusal().reason() + "."),
                    ParseException.FailureType.VALIDATION, UploadRefusal.fileType(field, sentName));
        }
        return verdict.type();
    }

    /**
     * Normalizes the uploaded filename according to Jahia's standard JCR node-name escaping rules.
     * Returns "upload" if the input is null/blank or if the escaped name becomes blank.
     */
    static String sanitizeFilename(String raw) {
        if (raw == null || raw.isBlank()) return "upload";
        String safe = JCRContentUtils.escapeLocalNodeName(FilenameUtils.getName(raw));
        return (safe == null || safe.isBlank()) ? "upload" : safe;
    }

}
