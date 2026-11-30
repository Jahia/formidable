package org.jahia.modules.formidable.quarantine.files;

import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.jahia.services.securityfilter.PermissionService;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.servlet.ServletOutputStream;
import javax.servlet.WriteListener;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The servlet of the download: the three controls against a forged request before the body is read, the body, the
 * headers of the file, and the status and code of each refusal, with no value of a submission in an answer.
 */
class DownloadServletTest {

    private static final String SITE_FIELD = "site";
    private static final String ID_FIELD = "id";
    private static final String ITEM_FIELD = "item";
    private static final String SITE = "siteA";
    private static final String ID = "6a1f0c3e-0000-4000-8000-000000000001/2026/11/19/held-00000000-0000-4000-8000-000000000000";
    private static final String ITEM = "item0";
    private static final String BODY = new JSONObject().put(SITE_FIELD, SITE).put(ID_FIELD,ID).put(ITEM_FIELD, ITEM).toString();
    private static final byte[] BYTES = "the bytes of the file".getBytes(StandardCharsets.UTF_8);
    /** A file name of the submitter: a value that no answer of a refusal may quote. */
    private static final String FILE_NAME = "claim.pdf";
    private static final String UNSUPPORTED = "UNSUPPORTED_MEDIA_TYPE";
    private static final String ERROR = "error";

    private DownloadServlet servlet;
    private FileDownloads downloads;
    private PermissionService permissions;
    private HttpServletRequest req;
    private HttpServletResponse resp;
    private final StringWriter written = new StringWriter();
    private final ByteArrayOutputStream sent = new ByteArrayOutputStream();

    @BeforeEach
    void setUp() throws Exception {
        downloads = mock(FileDownloads.class);
        permissions = mock(PermissionService.class);
        when(permissions.hasPermission(anyMap())).thenReturn(true);
        servlet = new DownloadServlet();
        servlet.setDownloads(downloads);
        servlet.setPermissionService(permissions);
        req = mock(HttpServletRequest.class);
        when(req.getHeader(DownloadServlet.HEADER)).thenReturn(DownloadServlet.HEADER_VALUE);
        when(req.getHeader(DownloadServlet.FETCH_SITE)).thenReturn("same-origin");
        when(req.getContentType()).thenReturn("application/json; charset=UTF-8");
        body(BODY);
        resp = mock(HttpServletResponse.class);
        when(resp.getWriter()).thenReturn(new PrintWriter(written));
        when(resp.getOutputStream()).thenReturn(new ServletOutputStream() {
            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setWriteListener(WriteListener listener) {
                // a test stream writes at once
            }

            @Override
            public void write(int b) {
                sent.write(b);
            }
        });
    }

    private void body(String text) throws Exception {
        when(req.getReader()).thenReturn(new BufferedReader(new StringReader(text)));
    }

    private JSONObject answer() {
        return new JSONObject(written.toString());
    }

    /** A request refused before the download: its status and code, and no call of the download. */
    private void assertRefusedBefore(int status, String code) throws Exception {
        servlet.doPost(req, resp);

        verify(resp).setStatus(status);
        assertEquals(code, answer().getString(DownloadServlet.CODE));
        verify(downloads, never()).download(anyString(), anyString(), anyString());
        verify(resp).setHeader("X-Content-Type-Options", "nosniff");
        verify(resp).setHeader("Cache-Control", "no-store");
    }

    @Test
    void theFileIsSentAsAnAttachmentThatTheBrowserNeitherSniffsNorStoresNorRuns() throws Exception {
        when(downloads.download(SITE, ID, ITEM)).thenReturn(new Download(FILE_NAME, BYTES));

        servlet.doPost(req, resp);

        verify(resp).setStatus(HttpServletResponse.SC_OK);
        verify(resp).setContentType("application/octet-stream");
        verify(resp).setHeader("Content-Disposition", "attachment; filename=\"claim.pdf\"; filename*=UTF-8''claim.pdf");
        verify(resp).setHeader("X-Content-Type-Options", "nosniff");
        verify(resp).setHeader("Cache-Control", "no-store");
        verify(resp).setHeader("Content-Security-Policy", "sandbox; default-src 'none'");
        verify(resp).setContentLength(BYTES.length);
        assertArrayEquals(BYTES, sent.toByteArray());
    }

    @Test
    void aRequestThatTheApiFilterDoesNotAdmitIsRefused() throws Exception {
        when(permissions.hasPermission(anyMap())).thenReturn(false);

        assertRefusedBefore(HttpServletResponse.SC_FORBIDDEN, DownloadServlet.FORBIDDEN);
        verify(permissions).hasPermission(Map.of("api", DownloadServlet.API));
    }

    @Test
    void aRequestWithoutTheHeaderOfTheScreenIsRefused() throws Exception {
        when(req.getHeader(DownloadServlet.HEADER)).thenReturn(null);

        assertRefusedBefore(HttpServletResponse.SC_FORBIDDEN, DownloadServlet.FORBIDDEN);
    }

    @Test
    void aRequestWithAnotherValueOfTheHeaderIsRefused() throws Exception {
        when(req.getHeader(DownloadServlet.HEADER)).thenReturn("XMLHttpRequest");

        assertRefusedBefore(HttpServletResponse.SC_FORBIDDEN, DownloadServlet.FORBIDDEN);
    }

    @Test
    void aCrossSiteRequestIsRefused() throws Exception {
        when(req.getHeader(DownloadServlet.FETCH_SITE)).thenReturn("cross-site");

        assertRefusedBefore(HttpServletResponse.SC_FORBIDDEN, DownloadServlet.FORBIDDEN);
    }

    @Test
    void aRequestOfASiblingSiteIsRefused() throws Exception {
        when(req.getHeader(DownloadServlet.FETCH_SITE)).thenReturn("same-site");

        assertRefusedBefore(HttpServletResponse.SC_FORBIDDEN, DownloadServlet.FORBIDDEN);
    }

    @Test
    void aRequestWithNoFetchMetadataIsServedWhenTheOtherControlsPass() throws Exception {
        when(req.getHeader(DownloadServlet.FETCH_SITE)).thenReturn(null);
        when(downloads.download(SITE, ID, ITEM)).thenReturn(new Download(FILE_NAME, BYTES));

        servlet.doPost(req, resp);

        verify(resp).setStatus(HttpServletResponse.SC_OK);
    }

    @Test
    void aFormPostIsRefused() throws Exception {
        when(req.getContentType()).thenReturn("application/x-www-form-urlencoded");

        assertRefusedBefore(HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE, UNSUPPORTED);
    }

    @Test
    void aMediaTypeThatOnlyContainsJsonIsRefused() throws Exception {
        // a browser sends text/plain;application/json cross-site with no preflight: its essence is text/plain
        when(req.getContentType()).thenReturn("text/plain;application/json");

        assertRefusedBefore(HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE, UNSUPPORTED);
    }

    @Test
    void aRequestWithNoMediaTypeIsRefused() throws Exception {
        when(req.getContentType()).thenReturn(null);

        assertRefusedBefore(HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE, UNSUPPORTED);
    }

    @Test
    void aBodyThatIsNotJsonIsRefused() throws Exception {
        body("site=siteA");

        assertRefusedBefore(HttpServletResponse.SC_BAD_REQUEST, DownloadServlet.BAD_REQUEST);
    }

    @Test
    void aBodyWithoutTheItemIsRefused() throws Exception {
        body(new JSONObject().put(SITE_FIELD, SITE).put(ID_FIELD,ID).toString());

        assertRefusedBefore(HttpServletResponse.SC_BAD_REQUEST, DownloadServlet.BAD_REQUEST);
    }

    @Test
    void aBodyAboveTheLimitIsRefused() throws Exception {
        body(new JSONObject().put(SITE_FIELD, SITE).put(ID_FIELD,"x".repeat(DownloadServlet.MAX_BODY)).put(ITEM_FIELD, ITEM)
                .toString());

        assertRefusedBefore(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, DownloadServlet.BAD_REQUEST);
    }

    /** A refusal of the download: its status, its code and its fixed message, with no file name. */
    private void assertRefusal(DownloadRefusedException.Reason reason, int status) throws Exception {
        when(downloads.download(SITE, ID, ITEM)).thenThrow(new DownloadRefusedException(reason));

        servlet.doPost(req, resp);

        verify(resp).setStatus(status);
        verify(resp).setContentType(DownloadServlet.JSON);
        verify(resp, never()).setHeader(eq("Content-Disposition"), anyString());
        JSONObject answer = answer();
        assertEquals(reason.name(), answer.getString(DownloadServlet.CODE));
        assertEquals(reason.message(), answer.getString(ERROR));
        assertFalse(written.toString().contains(FILE_NAME));
        assertEquals(0, sent.size(), "no byte");
    }

    @Test
    void eachRefusalOfTheDownloadHasItsStatusAndCode() throws Exception {
        assertRefusal(DownloadRefusedException.Reason.NOT_FOUND, HttpServletResponse.SC_NOT_FOUND);
    }

    @Test
    void aFileAccessThatDoesNotAllowItIsForbidden() throws Exception {
        assertRefusal(DownloadRefusedException.Reason.NOT_ALLOWED, HttpServletResponse.SC_FORBIDDEN);
    }

    @Test
    void aSubmissionThatIsNotInReviewIsAConflict() throws Exception {
        assertRefusal(DownloadRefusedException.Reason.NOT_IN_REVIEW, HttpServletResponse.SC_CONFLICT);
    }

    @Test
    void aSubmissionInUseIsAConflict() throws Exception {
        assertRefusal(DownloadRefusedException.Reason.CONFLICT, HttpServletResponse.SC_CONFLICT);
    }

    @Test
    void bytesThatChangedAreUnprocessable() throws Exception {
        assertRefusal(DownloadRefusedException.Reason.INTEGRITY_FAILED, 422);
    }

    @Test
    void aFailureOfTheRepositoryAnswersAFixedMessage() throws Exception {
        when(downloads.download(SITE, ID, ITEM)).thenThrow(new QuarantineStoreException("Could not read " + FILE_NAME));

        servlet.doPost(req, resp);

        verify(resp).setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        assertEquals(DownloadServlet.FAILED_CODE, answer().getString(DownloadServlet.CODE));
        assertEquals(DownloadServlet.FAILED, answer().getString(ERROR));
        assertEquals(0, sent.size());
    }
}
