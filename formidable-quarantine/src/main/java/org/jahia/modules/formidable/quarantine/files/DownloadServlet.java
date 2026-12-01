package org.jahia.modules.formidable.quarantine.files;

import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.jahia.services.securityfilter.PermissionService;
import org.json.JSONException;
import org.json.JSONObject;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.servlet.Servlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The download of a held file, {@code POST /modules/formidable-quarantine/download}, with the JSON body
 * {@code {"site": "<siteKey>", "id": "<held id>", "item": "item0"}}. {@link FileDownloads} decides; this servlet checks
 * the request and writes the answer.
 *
 * <p>The request. The manager screen sends it with {@code fetch}, and a forged page cannot, in each of four ways:</p>
 * <ul>
 * <li>the API security filter of the platform admits it through the scope {@code formidable-quarantine}, applied only
 * to a request whose {@code Origin} or {@code Referer} is this server (api {@value #API});</li>
 * <li>it carries the header {@value #HEADER} with the value {@value #HEADER_VALUE}: a page of another origin cannot add a
 * header that is not CORS-safelisted without a preflight, which nothing grants;</li>
 * <li>its {@code Sec-Fetch-Site}, when present, is {@code same-origin};</li>
 * <li>its media type is exactly {@code application/json}, compared on its essence: a form post cannot send it.</li>
 * </ul>
 * <p>Each refusal is a 403, or a 415 for the media type, before the body is read.</p>
 *
 * <p>The answer. The file is never served inline: {@code application/octet-stream}, {@code Content-Disposition:
 * attachment} with an RFC 6266 name ({@link ContentDisposition}), {@code X-Content-Type-Options: nosniff},
 * {@code Cache-Control: no-store} and {@code Content-Security-Policy: sandbox; default-src 'none'}. A refusal is JSON,
 * {@code {"code": ..., "error": ...}}, with a fixed message, and the same headers of no sniffing and no store:
 * 404 {@code NOT_FOUND} for a site, a submission, an item or a permission the user lacks, one answer; 403
 * {@code NOT_ALLOWED} when the file access does not allow it; 409 {@code NOT_IN_REVIEW} or {@code CONFLICT}; 422
 * {@code INTEGRITY_FAILED}; 400 or 413 {@code BAD_REQUEST} for a body that is not three strings of JSON, or too long;
 * 500 {@code FAILED}. No value of a submission is in an answer or a log line.</p>
 */
@Component(service = {HttpServlet.class, Servlet.class}, property = {"alias=/formidable-quarantine/download"},
        immediate = true)
public class DownloadServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    /** The api of the scope {@code formidable-quarantine} of the API security filter that admits the request. */
    static final String API = "formidable-quarantine-download";
    static final String HEADER = "X-Requested-With";
    static final String HEADER_VALUE = "formidable-quarantine";
    static final String FETCH_SITE = "Sec-Fetch-Site";
    static final String JSON = "application/json";
    /** The longest body read: three short values. */
    static final int MAX_BODY = 4096;
    static final String CSP = "sandbox; default-src 'none'";
    static final String REFUSED = "The request is refused";
    static final String FAILED = "The download failed";
    static final String CODE = "code";
    static final String FORBIDDEN = "FORBIDDEN";
    static final String BAD_REQUEST = "BAD_REQUEST";
    static final String FAILED_CODE = "FAILED";

    private final transient AtomicReference<FileDownloads> downloads = new AtomicReference<>();
    private final transient AtomicReference<PermissionService> permissionService = new AtomicReference<>();
    private final transient Logger log;

    public DownloadServlet() {
        this(LoggerFactory.getLogger(DownloadServlet.class));
    }

    DownloadServlet(Logger log) {
        this.log = log;
    }

    @Reference
    public void setDownloads(FileDownloads service) {
        downloads.set(service);
    }

    @Reference
    public void setPermissionService(PermissionService service) {
        permissionService.set(service);
    }

    /** The three values of the body. */
    record Body(String site, String id, String item) {
    }

    /** A request refused before the download: its status and code. */
    private static final class Refused extends Exception {
        private static final long serialVersionUID = 1L;
        private final int status;
        private final String code;

        Refused(int status, String code) {
            super(REFUSED);
            this.status = status;
            this.code = code;
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) {
        noSniffNoStore(resp);
        try {
            checkRequest(req);
            Body body = bodyOf(req);
            Download download = downloads().download(body.site(), body.id(), body.item());
            send(resp, download);
        } catch (Refused e) {
            // the code alone: a scope that is not granted or a proxy that drops Origin shows here
            log.info("A download request was refused: {} {}", e.status, e.code);
            refuse(resp, e.status, e.code, REFUSED);
        } catch (DownloadRefusedException e) {
            refuse(resp, statusOf(e.reason()), e.reason().name(), e.getMessage());
        } catch (QuarantineStoreException e) {
            // the store names a path and an item, never a value
            if (log.isWarnEnabled()) {
                log.warn("A download failed: {}", e.getMessage());
            }
            refuse(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, FAILED_CODE, FAILED);
        } catch (RuntimeException e) {
            // the classes and the frame alone: a message may name a value
            if (log.isWarnEnabled()) {
                log.warn("A download failed with {}", where(e));
            }
            refuse(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, FAILED_CODE, FAILED);
        }
    }

    /** The class of a failure, the class of its cause and the frame that threw: no message. */
    static String where(Exception e) {
        StackTraceElement[] trace = e.getStackTrace();
        String frame = trace.length == 0 ? "an unknown frame" : trace[0].toString();
        Throwable cause = e.getCause();
        return e.getClass().getName() + (cause == null ? "" : " caused by " + cause.getClass().getName()) + " at "
                + frame;
    }

    /** The four controls against a forged request, before the body is read. */
    void checkRequest(HttpServletRequest req) throws Refused {
        if (!isAdmittedByTheApiFilter()) {
            throw new Refused(HttpServletResponse.SC_FORBIDDEN, FORBIDDEN);
        }
        if (!HEADER_VALUE.equals(req.getHeader(HEADER))) {
            throw new Refused(HttpServletResponse.SC_FORBIDDEN, FORBIDDEN);
        }
        String fetchSite = req.getHeader(FETCH_SITE);
        if (fetchSite != null && !"same-origin".equalsIgnoreCase(fetchSite.trim())) {
            throw new Refused(HttpServletResponse.SC_FORBIDDEN, FORBIDDEN);
        }
        if (!JSON.equals(essence(req.getContentType()))) {
            throw new Refused(HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE");
        }
    }

    /** The media type before its parameters, trimmed and in lower case; {@code null} for none. */
    static String essence(String contentType) {
        return contentType == null ? null : contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    }

    boolean isAdmittedByTheApiFilter() {
        PermissionService permissions = permissionService.get();
        if (permissions == null) {
            return false;
        }
        Map<String, Object> query = new HashMap<>();
        query.put("api", API);
        return permissions.hasPermission(query);
    }

    /** The body: at most {@value #MAX_BODY} characters of JSON, three strings. */
    static Body bodyOf(HttpServletRequest req) throws Refused {
        char[] buffer = new char[MAX_BODY + 1];
        int length = 0;
        try (Reader reader = req.getReader()) {
            int read = 0;
            while (length <= MAX_BODY && read >= 0) {
                read = reader.read(buffer, length, buffer.length - length);
                length += Math.max(read, 0);
            }
        } catch (IOException e) {
            throw new Refused(HttpServletResponse.SC_BAD_REQUEST, BAD_REQUEST);
        }
        if (length > MAX_BODY) {
            throw new Refused(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, BAD_REQUEST);
        }
        Body body;
        try {
            JSONObject json = new JSONObject(new String(buffer, 0, length));
            body = new Body(json.optString("site", null), json.optString("id", null), json.optString("item", null));
        } catch (JSONException e) {
            throw new Refused(HttpServletResponse.SC_BAD_REQUEST, BAD_REQUEST);
        }
        if (body.site() == null || body.id() == null || body.item() == null) {
            throw new Refused(HttpServletResponse.SC_BAD_REQUEST, BAD_REQUEST);
        }
        return body;
    }

    static int statusOf(DownloadRefusedException.Reason reason) {
        return switch (reason) {
            case NOT_FOUND -> HttpServletResponse.SC_NOT_FOUND;
            case NOT_ALLOWED -> HttpServletResponse.SC_FORBIDDEN;
            // Unprocessable Content: the request is sound, the bytes are not
            case INTEGRITY_FAILED -> 422;
            case NOT_IN_REVIEW, CONFLICT -> HttpServletResponse.SC_CONFLICT;
        };
    }

    /** On every answer, the file and a refusal alike. */
    private static void noSniffNoStore(HttpServletResponse resp) {
        resp.setHeader("X-Content-Type-Options", "nosniff");
        resp.setHeader("Cache-Control", "no-store");
    }

    private static void send(HttpServletResponse resp, Download download) throws QuarantineStoreException {
        resp.setStatus(HttpServletResponse.SC_OK);
        resp.setContentType("application/octet-stream");
        resp.setHeader("Content-Disposition", ContentDisposition.attachment(download.fileName()));
        resp.setHeader("Content-Security-Policy", CSP);
        resp.setContentLength(download.bytes().length);
        try {
            OutputStream out = resp.getOutputStream();
            out.write(download.bytes());
            out.flush();
        } catch (IOException e) {
            // the audit recorded the download: the client went away while it read
            throw new QuarantineStoreException("The answer of a download could not be written", e);
        }
    }

    private void refuse(HttpServletResponse resp, int status, String code, String message) {
        if (resp.isCommitted()) {
            return;
        }
        resp.setStatus(status);
        resp.setContentType(JSON);
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        try {
            resp.getWriter().write(new JSONObject().put(CODE, code).put("error", message).toString());
        } catch (IOException e) {
            String why = e.getClass().getName();
            log.warn("The answer {} {} of a refused download could not be written: {}", status, code, why);
        }
    }

    private FileDownloads downloads() {
        FileDownloads service = downloads.get();
        if (service == null) {
            throw new IllegalStateException("FileDownloads is not available");
        }
        return service;
    }
}
