package org.jahia.modules.formidable.engine.servlet;

import org.apache.commons.io.FilenameUtils;
import org.apache.tika.Tika;
import org.jahia.modules.formidable.engine.config.uploads.UploadsConfigService;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import javax.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;
import static org.mockito.Mockito.when;

/**
 * The limits of an upload, on real multipart bodies read by commons-fileupload: each limit refused with its own failure
 * type, which the pipeline turns into its own code, and the file type checked on its content and its last extension.
 */
class FormDataParserLimitsTest {

    private static final String DOCUMENT = "document";
    private static final String ATTACHMENTS = "attachments";
    private static final String FULL_NAME = "fullName";
    private static final long FILE_LIMIT = 1024;
    private static final long REQUEST_LIMIT = 8192;
    private static final FormDataParser.FieldMetadata FORM = new FormDataParser.FieldMetadata(Map.of(
            DOCUMENT, UploadBodies.fileField(),
            ATTACHMENTS, UploadBodies.fileField(),
            FULL_NAME, UploadBodies.textField()));

    /** Parses with a plain sanitiser: Jahia's JCRContentUtils needs a Jahia runtime to initialise. */
    static FormDataParser.ParseResult parse(HttpServletRequest req, UploadsConfigService config) throws Exception {
        return FormDataParser.parseAll(req, config, FORM, FilenameUtils::getName);
    }

    private static UploadsConfigService textLimits(int maxFiles) {
        return UploadBodies.limits(FILE_LIMIT, REQUEST_LIMIT, maxFiles, "txt", "pdf");
    }

    private static FormDataParser.ParseException refusal(HttpServletRequest req, UploadsConfigService config) {
        return assertThrows(FormDataParser.ParseException.class, () -> parse(req, config));
    }

    @Test
    void aFileOfExactlyTheLimitPasses() throws Exception {
        byte[] body = UploadBodies.body().file(DOCUMENT, "limit.txt", UploadBodies.text((int) FILE_LIMIT)).end();

        FormDataParser.ParseResult result = parse(UploadBodies.declared(body), textLimits(10));

        assertEquals(1, result.files().size());
        assertEquals(FILE_LIMIT, result.files().get(0).size());
    }

    @Test
    void aFileOneByteOverTheLimitIsRefusedAsTooLarge() throws Exception {
        // Verifies the cause is unwrapped: commons-fileupload throws the size error inside an IOException of the part's
        // stream, which used to be read as a broken stream (FMDB-007).
        byte[] body = UploadBodies.body().text(FULL_NAME, "Ada")
                .file(DOCUMENT, "C:\\Users\\ada\\over.txt", UploadBodies.text((int) FILE_LIMIT + 1)).end();

        FormDataParser.ParseException error = refusal(UploadBodies.declared(body), textLimits(10));

        assertEquals(FormDataParser.ParseException.FailureType.FILE_TOO_LARGE, error.failureType());
        assertEquals(UploadRefusal.fileTooLarge(DOCUMENT, "over.txt", FILE_LIMIT), error.upload());
        assertTrue(error.getMessage().contains("'document'") && error.getMessage().contains("1024 bytes"), error.getMessage());
        assertFalse(error.getMessage().contains("over.txt"), "the log line names the field, never the file");
    }

    @Test
    void aChunkedBodyOverTheRequestLimitIsRefusedAsRequestTooLarge() throws Exception {
        // Verifies the streamed case: no Content-Length, so the early guard lets it in, and the parser stops it.
        UploadsConfigService config = UploadBodies.limits(REQUEST_LIMIT * 4, REQUEST_LIMIT, 10, "txt");
        byte[] body = UploadBodies.body().file(DOCUMENT, "big.txt", UploadBodies.text((int) REQUEST_LIMIT * 2)).end();

        FormDataParser.ParseException error = refusal(UploadBodies.chunked(body), config);

        assertEquals(FormDataParser.ParseException.FailureType.REQUEST_TOO_LARGE, error.failureType());
        assertEquals(UploadRefusal.requestTooLarge(REQUEST_LIMIT), error.upload());
    }

    @Test
    void aDeclaredBodyOverTheRequestLimitIsRefusedAsRequestTooLarge() throws Exception {
        // Verifies the case the early guard of the pipeline normally takes, should the parser see it first.
        UploadsConfigService config = UploadBodies.limits(REQUEST_LIMIT * 4, REQUEST_LIMIT, 10, "txt");
        byte[] body = UploadBodies.body().file(DOCUMENT, "big.txt", UploadBodies.text((int) REQUEST_LIMIT * 2)).end();

        FormDataParser.ParseException error = refusal(UploadBodies.declared(body), config);

        assertEquals(FormDataParser.ParseException.FailureType.REQUEST_TOO_LARGE, error.failureType());
    }

    @Test
    void theFileCountLimitIsEnforcedAcrossFields() throws Exception {
        // Verifies the count the streaming API never made: setFileCountMax is read by parseRequest only, so a form used
        // to take any number of files. Here two files pass a limit of two, and a third one in another field does not.
        UploadsConfigService config = textLimits(2);
        UploadBodies.Body two = UploadBodies.body()
                .file(ATTACHMENTS, "a.txt", UploadBodies.text(10))
                .file(ATTACHMENTS, "b.txt", UploadBodies.text(10));

        // The third file is of a refused type: read, it would get FMDB-010, so the count must come first.
        FormDataParser.ParseException error = refusal(
                UploadBodies.declared(two.file(DOCUMENT, "c.exe", UploadBodies.PDF).end()), config);

        assertEquals(FormDataParser.ParseException.FailureType.TOO_MANY_FILES_IN_REQUEST, error.failureType());
        assertEquals(UploadRefusal.tooManyFiles(null, 2), error.upload());
    }

    @Test
    void aRequestOfExactlyThePartLimitPasses() throws Exception {
        UploadsConfigService config = textLimits(10);
        when(config.getUploadMaxPartCount()).thenReturn(3);
        byte[] body = UploadBodies.body().text(FULL_NAME, "Ada").text("undeclared", "x").text(FULL_NAME, "Lovelace").end();

        FormDataParser.ParseResult result = parse(UploadBodies.declared(body), config);

        assertEquals(List.of("Ada", "Lovelace"), result.parameters().get(FULL_NAME));
    }

    @Test
    void thePartPastThePartLimitIsRefusedBeforeItIsRead() throws Exception {
        // Verifies that every part counts, text and file, declared or not, at its header: the part past the limit is a
        // file over the size limit, which a read would refuse as FMDB-019 instead.
        UploadsConfigService config = textLimits(10);
        when(config.getUploadMaxPartCount()).thenReturn(3);
        byte[] body = UploadBodies.body().text(FULL_NAME, "Ada").text("undeclared", "x")
                .file(DOCUMENT, "a.txt", UploadBodies.text(10))
                .file(DOCUMENT, "big.txt", UploadBodies.text((int) FILE_LIMIT + 1)).end();

        FormDataParser.ParseException error = refusal(UploadBodies.declared(body), config);

        assertEquals(FormDataParser.ParseException.FailureType.TOO_MANY_PARTS, error.failureType());
        assertEquals(UploadRefusal.tooManyParts(3), error.upload());
    }

    @Test
    void aPartWithNoNameButWithContentCountsAsAFile() throws Exception {
        // Verifies that the count cannot be skipped with filename="": on a field that takes any file, such a part with
        // bytes is stored, so it counts.
        UploadsConfigService config = UploadBodies.limits(FILE_LIMIT, REQUEST_LIMIT, 2, "*/*");
        byte[] body = UploadBodies.body()
                .file(DOCUMENT, "", UploadBodies.text(10))
                .file(DOCUMENT, "", UploadBodies.text(10))
                .file(DOCUMENT, "", UploadBodies.text(10)).end();

        FormDataParser.ParseException error = refusal(UploadBodies.declared(body), config);

        assertEquals(FormDataParser.ParseException.FailureType.TOO_MANY_FILES_IN_REQUEST, error.failureType());
    }

    @Test
    void aPartWithNoNamePastTheCountIsRefusedAtItsFirstByte() throws Exception {
        // Verifies that such a part is counted before the server buffers it: read whole, it would be too large.
        UploadsConfigService config = UploadBodies.limits(FILE_LIMIT, REQUEST_LIMIT, 1, "*/*");
        byte[] body = UploadBodies.body()
                .file(DOCUMENT, "a.txt", UploadBodies.text(10))
                .file(DOCUMENT, "", UploadBodies.text((int) FILE_LIMIT + 1)).end();

        FormDataParser.ParseException error = refusal(UploadBodies.declared(body), config);

        assertEquals(FormDataParser.ParseException.FailureType.TOO_MANY_FILES_IN_REQUEST, error.failureType());
    }

    @Test
    void anUndeclaredPartOverTheFileLimitNamesNoField() throws Exception {
        // Verifies that a part the form does not declare, refused by commons-fileupload on its own Content-Length
        // before the whitelist runs, puts the name the client chose neither in the log line nor in the answer.
        byte[] body = UploadBodies.body()
                .fileDeclaringItsSize("chosenByTheClient", "x.txt", UploadBodies.text((int) FILE_LIMIT + 1)).end();

        FormDataParser.ParseException error = refusal(UploadBodies.declared(body), textLimits(10));

        assertEquals(FormDataParser.ParseException.FailureType.FILE_TOO_LARGE, error.failureType());
        assertEquals(UploadRefusal.fileTooLarge(null, null, FILE_LIMIT), error.upload());
        assertFalse(error.getMessage().contains("chosenByTheClient"), error.getMessage());
    }

    @Test
    void aFileNameWithANulCharacterOverTheLimitStaysAFileTooLarge() throws Exception {
        // Verifies that the raw name commons-fileupload gives with its size error, never checked for NUL, cannot turn
        // the refusal into an unexpected error: the answer names no file.
        byte[] body = UploadBodies.body()
                .fileDeclaringItsSize(DOCUMENT, "a\0.pdf", UploadBodies.text((int) FILE_LIMIT + 1)).end();

        FormDataParser.ParseException error = refusal(UploadBodies.declared(body), textLimits(10));

        assertEquals(FormDataParser.ParseException.FailureType.FILE_TOO_LARGE, error.failureType());
        assertEquals(UploadRefusal.fileTooLarge(DOCUMENT, null, FILE_LIMIT), error.upload());
    }

    @Test
    void aTextValueOverTheLimitIsNamedWithoutAFileName() throws Exception {
        byte[] body = UploadBodies.body().text(FULL_NAME, "a".repeat((int) FILE_LIMIT + 1)).end();

        FormDataParser.ParseException error = refusal(UploadBodies.declared(body), textLimits(10));

        assertEquals(FormDataParser.ParseException.FailureType.FILE_TOO_LARGE, error.failureType());
        assertEquals(UploadRefusal.fileTooLarge(FULL_NAME, null, FILE_LIMIT), error.upload());
    }

    @Test
    void aStreamedFileNameWithANulCharacterIsABrokenStream() throws Exception {
        byte[] body = UploadBodies.body().file(DOCUMENT, "a\0.pdf", UploadBodies.text(10)).end();

        FormDataParser.ParseException error = refusal(UploadBodies.declared(body), textLimits(10));

        assertEquals(FormDataParser.ParseException.FailureType.TECHNICAL, error.failureType());
        assertNull(error.upload());
    }

    @Test
    void aNestedMultipartPartWithNoBoundaryIsABrokenStream() throws Exception {
        // Verifies that a runtime failure of commons-fileupload on what the client sent stays a broken stream: a
        // client could otherwise trigger an internal error and its stack trace at will.
        byte[] body = UploadBodies.body().partOfType("anything", "multipart/mixed").end();

        FormDataParser.ParseException error = refusal(UploadBodies.declared(body), textLimits(10));

        assertEquals(FormDataParser.ParseException.FailureType.TECHNICAL, error.failureType());
        assertTrue(error.getMessage().endsWith("(NullPointerException)"), "the log names the kind of failure: " + error.getMessage());
    }

    @Test
    void aServerFaultIsNoBrokenStream() throws Exception {
        // Verifies that a runtime failure of the server, here in the name sanitiser, is not reported as FMDB-007, which
        // names a broken body: it reaches the servlet as an internal error, with its stack trace.
        byte[] body = UploadBodies.body().file(DOCUMENT, "a.txt", UploadBodies.text(10)).end();
        HttpServletRequest req = UploadBodies.declared(body);
        UploadsConfigService config = textLimits(10);
        UnaryOperator<String> faultySanitizer = name -> {
            throw new IllegalStateException("a server fault");
        };

        assertThrows(IllegalStateException.class, () -> FormDataParser.parseAll(req, config, FORM, faultySanitizer));
    }

    @Test
    void anEmptyFileInputIsNoFileForTheCount() throws Exception {
        // Verifies what a browser sends for a file field left empty, a part with a blank name: not a file.
        byte[] body = UploadBodies.body()
                .file(ATTACHMENTS, "a.txt", UploadBodies.text(10))
                .file(ATTACHMENTS, "b.txt", UploadBodies.text(10))
                .file(DOCUMENT, "", new byte[0]).end();

        FormDataParser.ParseResult result = parse(UploadBodies.declared(body), textLimits(2));

        assertEquals(2, result.files().size());
    }

    @Test
    void theCountIsKeptPerFieldToo() {
        FormDataParser.FileCounts counts = new FormDataParser.FileCounts();
        counts.add(ATTACHMENTS);
        counts.add(ATTACHMENTS);
        counts.add(DOCUMENT);

        assertEquals(3, counts.total());
        assertEquals(2, counts.inField(ATTACHMENTS));
        assertEquals(1, counts.inField(DOCUMENT));
        assertEquals(0, counts.inField("other"));
    }

    @Test
    void aRefusalCarriesOneLimitAtMost() {
        assertThrows(IllegalArgumentException.class, () -> new UploadRefusal(DOCUMENT, null, 10, 3, -1));
        assertThrows(IllegalArgumentException.class, () -> new UploadRefusal(null, null, -1, 3, 5));
        assertThrows(IllegalArgumentException.class, () -> new UploadRefusal(DOCUMENT, null, -2, -1, -1));
        assertThrows(IllegalArgumentException.class, () -> new UploadRefusal(DOCUMENT, null, -1, -2, -1));
        assertThrows(IllegalArgumentException.class, () -> new UploadRefusal(null, null, -1, -1, -2));
    }

    @Test
    void aBrokenStreamStaysTechnical() throws Exception {
        // Verifies FMDB-007 keeps the broken stream only: a body cut short, no limit involved, no upload details.
        byte[] body = UploadBodies.body().file(DOCUMENT, "cut.txt", UploadBodies.text(100)).cut();

        FormDataParser.ParseException error = refusal(UploadBodies.declared(body), textLimits(10));

        assertEquals(FormDataParser.ParseException.FailureType.TECHNICAL, error.failureType());
        assertNull(error.upload());
    }

    private record TypeCase(String name, byte[] data, String allowed, String storedAs) {
    }

    @Test
    void theContainerRowsReachTheFamilyRule() {
        // Verifies that the container bodies of the table below are read as their family, not as the kind they are
        // stored as: each row then goes through the family rule.
        Tika tika = new Tika();
        assertAll(
                () -> assertEquals("application/x-tika-ooxml", tika.detect(UploadBodies.XLSX)),
                () -> assertEquals("application/x-tika-msoffice", tika.detect(UploadBodies.OLE2)),
                () -> assertEquals("application/x-matroska", tika.detect(UploadBodies.WEBM)),
                () -> assertEquals("application/x-matroska", tika.detect(UploadBodies.MKV)),
                () -> assertEquals("video/quicktime", tika.detect(UploadBodies.MP4_ISOM)));
    }

    @TestFactory
    Stream<DynamicTest> theContentAndTheLastExtensionMustBothMatch() {
        // Verifies on real bytes that the content, detected with no name as a hint, and the last extension must both be
        // the field's types. storedAs null: refused with FMDB-010.
        return Stream.of(
                new TypeCase("test.pdf.exe", UploadBodies.PDF, "pdf", null),
                new TypeCase("test.exe.pdf", UploadBodies.RANDOM, "pdf", null),
                new TypeCase("test.PDF", UploadBodies.PDF, "pdf", "application/pdf"),
                new TypeCase("test.pdf", UploadBodies.PDF, "pdf", "application/pdf"),
                new TypeCase("upload", UploadBodies.PDF, "pdf", null),
                new TypeCase("data.csv", UploadBodies.CSV, "csv", "text/csv"),
                new TypeCase("data.CSV", UploadBodies.CSV, "csv", "text/csv"),
                new TypeCase("data.csv", UploadBodies.RANDOM, "csv", null),
                new TypeCase("notes.txt", UploadBodies.RANDOM, "txt", null),
                new TypeCase("notes.txt", UploadBodies.PDF, "txt", null),
                new TypeCase("letter.docx", UploadBodies.DOCX, "docx",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
                new TypeCase("letter.doc", UploadBodies.OLE2, "doc", "application/msword"),
                new TypeCase("book.xlsx", UploadBodies.XLSX, "xlsx",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
                new TypeCase("book.xls", UploadBodies.OLE2, "xls", "application/vnd.ms-excel"),
                new TypeCase("clip.webm", UploadBodies.WEBM, "webm", "video/webm"),
                new TypeCase("clip.mkv", UploadBodies.MKV, "mkv", "video/x-matroska"),
                new TypeCase("clip-isom.mp4", UploadBodies.MP4_ISOM, "mp4", "video/mp4"),
                new TypeCase("clip.ogv", UploadBodies.OGG_THEORA, "ogv", "video/theora"),
                new TypeCase("clip.mp4", UploadBodies.MP4, "mp4", "video/mp4")
        ).map(each -> dynamicTest(each.name() + " on a " + each.allowed() + " field", () -> {
            UploadsConfigService config = UploadBodies.limits(1_048_576, 2_097_152, 10, each.allowed());
            HttpServletRequest req = UploadBodies.declared(UploadBodies.body().file(DOCUMENT, each.name(), each.data()).end());
            if (each.storedAs() == null) {
                FormDataParser.ParseException error = refusal(req, config);
                assertEquals(FormDataParser.ParseException.FailureType.VALIDATION, error.failureType());
                assertEquals(UploadRefusal.fileType(DOCUMENT, each.name()), error.upload());
            } else {
                List<FormDataParser.FormFile> files = parse(req, config).files();
                assertEquals(1, files.size());
                assertEquals(each.storedAs(), files.get(0).mimeType());
                assertEquals(each.name(), files.get(0).originalName());
            }
        }));
    }
}
