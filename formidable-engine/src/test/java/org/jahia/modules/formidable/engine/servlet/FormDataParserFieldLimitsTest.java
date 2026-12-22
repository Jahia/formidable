package org.jahia.modules.formidable.engine.servlet;

import org.apache.commons.io.FilenameUtils;
import org.jahia.modules.formidable.engine.config.uploads.UploadsConfigService;
import org.jahia.modules.formidable.engine.files.FileFieldLimits;
import org.junit.jupiter.api.Test;

import javax.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The limits of a file field on real multipart bodies: its maximum size of one file and its maximum number of files,
 * each the lower of the field's value and the server's, enforced in the same read as the server limits.
 */
class FormDataParserFieldLimitsTest {

    private static final String DOCUMENT = "document";
    private static final String OVER = "over.txt";
    private static final String TWO_KB = "two.txt";
    private static final long SERVER_FILE_BYTES = 4096;
    private static final long SERVER_REQUEST_BYTES = 65_536;
    /** 0.001 MB: 1,048 bytes, rounded down. */
    private static final double FIELD_MB = 0.001;
    private static final long FIELD_BYTES = 1048;

    private static FormDataParser.FieldMetadata form(FileFieldLimits limits) {
        return new FormDataParser.FieldMetadata(Map.of(
                DOCUMENT, UploadBodies.fileField(limits),
                "other", UploadBodies.fileField(),
                "fullName", UploadBodies.textField()));
    }

    private static UploadsConfigService server(long fileBytes, int files) {
        return UploadBodies.limits(fileBytes, SERVER_REQUEST_BYTES, files, "txt");
    }

    private static FormDataParser.ParseResult parse(HttpServletRequest req, UploadsConfigService config,
                                                    FileFieldLimits limits) throws Exception {
        return FormDataParser.parseAll(req, config, form(limits), FilenameUtils::getName);
    }

    private static FormDataParser.ParseException refusal(HttpServletRequest req, UploadsConfigService config,
                                                         FileFieldLimits limits) {
        FormDataParser.FieldMetadata metadata = form(limits);
        return assertThrows(FormDataParser.ParseException.class,
                () -> FormDataParser.parseAll(req, config, metadata, FilenameUtils::getName));
    }

    private static HttpServletRequest oneFile(String field, String name, int size) throws Exception {
        return UploadBodies.declared(UploadBodies.body().text("fullName", "Ada").file(field, name, UploadBodies.text(size)).end());
    }

    private static HttpServletRequest files(String field, int count) throws Exception {
        UploadBodies.Body body = UploadBodies.body();
        for (int i = 1; i <= count; i++) {
            body.file(field, "file" + i + ".txt", UploadBodies.text(10));
        }
        return UploadBodies.declared(body.end());
    }

    @Test
    void aFieldLimitLowerThanTheServerLimitIsEnforced() throws Exception {
        // Verifies the field's limit is read in the same stream read: a file of exactly the field's limit passes, one
        // byte more is refused with FMDB-019 and the field's limit, not the server's.
        FileFieldLimits limits = new FileFieldLimits(FIELD_MB, null, true);
        UploadsConfigService config = server(SERVER_FILE_BYTES, 10);

        assertEquals(1, parse(oneFile(DOCUMENT, "limit.txt", (int) FIELD_BYTES), config, limits).files().size());

        FormDataParser.ParseException error = refusal(oneFile(DOCUMENT, OVER, (int) FIELD_BYTES + 1), config, limits);
        assertEquals(FormDataParser.ParseException.FailureType.FILE_TOO_LARGE, error.failureType());
        assertEquals(UploadRefusal.fileTooLarge(DOCUMENT, OVER, FIELD_BYTES), error.upload());
        assertFalse(error.getMessage().contains(OVER), "the log line names the field, never the file");
    }

    @Test
    void aFileOverBothLimitsIsStoppedAtTheFieldLimit() throws Exception {
        // Verifies the read stops at the field's limit: commons-fileupload would stop it at the server's, and answer
        // the server's limit.
        FormDataParser.ParseException error = refusal(oneFile(DOCUMENT, OVER, 5000), server(SERVER_FILE_BYTES, 10),
                new FileFieldLimits(FIELD_MB, null, true));

        assertEquals(UploadRefusal.fileTooLarge(DOCUMENT, OVER, FIELD_BYTES), error.upload());
    }

    @Test
    void aFileOverTheFieldLimitIsRefusedWithoutReadingTheRestOfTheRequest() throws Exception {
        // Verifies the parser stops reading the request at the field's limit: closing the part's stream would
        // otherwise read the rest of the file from the network before the refusal.
        byte[] body = UploadBodies.body().file(DOCUMENT, OVER, UploadBodies.text(30_000)).end();
        try (ByteArrayInputStream source = new ByteArrayInputStream(body)) {
            FormDataParser.ParseException error = refusal(UploadBodies.declared(source, body.length),
                    server(SERVER_FILE_BYTES, 10), new FileFieldLimits(FIELD_MB, null, true));

            assertEquals(UploadRefusal.fileTooLarge(DOCUMENT, OVER, FIELD_BYTES), error.upload());
            assertTrue(source.available() > 20_000, "the rest of the file stays unread: " + source.available());
        }
    }

    @Test
    void aFileThatDeclaresItsSizeIsRefusedWithTheFieldLimit() throws Exception {
        // Verifies the refusal commons-fileupload makes at the part's header, from the size the part declares over
        // the server's limit: the answer names the field's lower limit, as for a file read up to it.
        HttpServletRequest declaring = UploadBodies.declared(UploadBodies.body()
                .fileDeclaringItsSize(DOCUMENT, OVER, UploadBodies.text((int) SERVER_FILE_BYTES + 1)).end());

        FormDataParser.ParseException error = refusal(declaring, server(SERVER_FILE_BYTES, 10),
                new FileFieldLimits(FIELD_MB, null, true));

        assertEquals(FormDataParser.ParseException.FailureType.FILE_TOO_LARGE, error.failureType());
        assertEquals(FIELD_BYTES, error.upload().maxBytes());
    }

    @Test
    void theFieldLimitBindsItsFieldOnly() throws Exception {
        // Verifies another file field of the form keeps the server limit.
        FileFieldLimits limits = new FileFieldLimits(FIELD_MB, null, true);

        FormDataParser.ParseResult result = parse(oneFile("other", "big.txt", (int) SERVER_FILE_BYTES),
                server(SERVER_FILE_BYTES, 10), limits);

        assertEquals(1, result.files().size());
    }

    @Test
    void anEmptyFieldValueTakesTheServerLimit() throws Exception {
        FileFieldLimits empty = new FileFieldLimits(null, null, true);
        UploadsConfigService config = server(SERVER_FILE_BYTES, 10);

        assertEquals(1, parse(oneFile(DOCUMENT, "limit.txt", (int) SERVER_FILE_BYTES), config, empty).files().size());

        FormDataParser.ParseException error = refusal(oneFile(DOCUMENT, OVER, (int) SERVER_FILE_BYTES + 1),
                config, empty);
        assertEquals(UploadRefusal.fileTooLarge(DOCUMENT, OVER, SERVER_FILE_BYTES), error.upload());
    }

    @Test
    void aFieldValueAboveAServerLimitLoweredLaterGivesWayToIt() throws Exception {
        // Verifies the case the save cannot see, end to end: the field was saved at 0.003 MB (3,145 bytes) under a
        // server limit of 4,096 bytes, then the administrator lowered the server limit to 1,024. The file is refused
        // at 1,024 bytes, where commons-fileupload and the field's effective limit (FileFieldLimitsTest) both stop it.
        FileFieldLimits saved = new FileFieldLimits(0.003, null, true);

        assertEquals(1, parse(oneFile(DOCUMENT, TWO_KB, 2048), server(SERVER_FILE_BYTES, 10), saved).files().size());

        FormDataParser.ParseException error = refusal(oneFile(DOCUMENT, TWO_KB, 2048), server(1024, 10), saved);
        assertEquals(FormDataParser.ParseException.FailureType.FILE_TOO_LARGE, error.failureType());
        assertEquals(UploadRefusal.fileTooLarge(DOCUMENT, TWO_KB, 1024), error.upload());
    }

    @Test
    void aFieldCountIsEnforcedWhenMultipleIsOn() throws Exception {
        FileFieldLimits two = new FileFieldLimits(null, 2L, true);
        UploadsConfigService config = server(SERVER_FILE_BYTES, 10);

        assertEquals(2, parse(files(DOCUMENT, 2), config, two).files().size());

        FormDataParser.ParseException error = refusal(files(DOCUMENT, 3), config, two);
        assertEquals(FormDataParser.ParseException.FailureType.TOO_MANY_FILES_IN_FIELD, error.failureType());
        assertEquals(UploadRefusal.tooManyFiles(DOCUMENT, 2), error.upload());
    }

    @Test
    void aFieldThatTakesOneFileRefusesASecondOneWhateverItsCount() throws Exception {
        // Verifies multiple off: the browser sends one file, and a request that sends two is refused, the field's count
        // setting ignored.
        FileFieldLimits single = new FileFieldLimits(null, 5L, false);
        UploadsConfigService config = server(SERVER_FILE_BYTES, 10);

        assertEquals(1, parse(files(DOCUMENT, 1), config, single).files().size());

        FormDataParser.ParseException error = refusal(files(DOCUMENT, 2), config, single);
        assertEquals(FormDataParser.ParseException.FailureType.TOO_MANY_FILES_IN_FIELD, error.failureType());
        assertEquals(UploadRefusal.tooManyFiles(DOCUMENT, 1), error.upload());
    }

    @Test
    void aNamelessPartCountsAgainstTheFieldLimitAtItsFirstByte() throws Exception {
        // Verifies a part sent with filename="" and content: counted when its first byte arrives, against the field's
        // count as against the request's.
        HttpServletRequest twoParts = UploadBodies.declared(UploadBodies.body()
                .file(DOCUMENT, "a.txt", UploadBodies.text(10))
                .file(DOCUMENT, "", UploadBodies.text(10)).end());

        FormDataParser.ParseException error = refusal(twoParts, server(SERVER_FILE_BYTES, 10),
                new FileFieldLimits(null, null, false));

        assertEquals(FormDataParser.ParseException.FailureType.TOO_MANY_FILES_IN_FIELD, error.failureType());
        assertEquals(UploadRefusal.tooManyFiles(DOCUMENT, 1), error.upload());
    }

    @Test
    void aFieldCountAboveTheServerCountGivesWayToTheRequestLimit() throws Exception {
        // Verifies the order: the request limit first, so a field whose own count is not the lower one gets FMDB-021.
        FileFieldLimits fifty = new FileFieldLimits(null, 50L, true);

        FormDataParser.ParseException error = refusal(files(DOCUMENT, 4), server(SERVER_FILE_BYTES, 3), fifty);

        assertEquals(FormDataParser.ParseException.FailureType.TOO_MANY_FILES_IN_REQUEST, error.failureType());
        assertEquals(UploadRefusal.tooManyFiles(null, 3), error.upload());
    }
}
