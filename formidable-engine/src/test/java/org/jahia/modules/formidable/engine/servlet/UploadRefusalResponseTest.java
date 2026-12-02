package org.jahia.modules.formidable.engine.servlet;

import org.apache.commons.io.FilenameUtils;
import org.jahia.modules.formidable.engine.api.FormAction;
import org.jahia.modules.formidable.engine.config.captcha.CaptchaConfigService;
import org.jahia.modules.formidable.engine.config.fieldactions.FieldActionsConfigService;
import org.jahia.modules.formidable.engine.config.uploads.UploadsConfigService;
import org.jahia.modules.formidable.engine.files.FileFieldLimits;
import org.jahia.modules.formidable.engine.options.FormidableOptionsSourceService;
import org.jahia.services.content.JCRTemplate;
import org.json.JSONObject;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.mockito.ArgumentCaptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Each upload refusal end to end, from a real multipart body to the HTTP status and the JSON body: the pipeline's early
 * guard and its parse step, with the real parser, behind the servlet's writer.
 */
class UploadRefusalResponseTest {

    private static final long FILE_LIMIT = 1024;
    private static final long REQUEST_LIMIT = 8192;
    private static final FormFieldMetadataCollector.Result FORM = new FormFieldMetadataCollector.Result(
            Map.of("document", UploadBodies.fileField(), "attachments", UploadBodies.fileField(),
                    "limited", UploadBodies.fileField().withFileLimits(new FileFieldLimits(0.0005, 2L, true)),
                    "single", UploadBodies.fileField().withFileLimits(new FileFieldLimits(null, null, false))),
            Map.of(), Map.of(), Map.of());

    private record Answer(int status, JSONObject body) {
    }

    /** A servlet whose pipeline runs the guard, the metadata and the parse steps on the body, the parser given. */
    private static FormSubmitServlet servlet(UploadsConfigService config, FormSubmissionPipeline.MultipartParserAdapter parser) {
        FormSubmitServlet servlet = new FormSubmitServlet() {
            @Override
            boolean isRequestAllowed() {
                return true;
            }

            @Override
            FormSubmissionPipeline createPipeline() {
                return new FormSubmissionPipeline(new FormSubmissionPipeline.Themes(config, mock(CaptchaConfigService.class),
                        mock(FieldActionsConfigService.class)), List.<FormAction>of(),
                        (formId, locale) -> FORM, JCRTemplate::getInstance, parser,
                        locale -> mock(org.jahia.services.content.JCRSessionWrapper.class), () -> false) {
                    @Override
                    void run(HttpServletRequest req) throws SubmissionException {
                        step(this, "guardContentLength", req);
                        step(this, "collectFormFieldInfo", null);
                        step(this, "parseMultipart", req);
                    }
                };
            }
        };
        servlet.setUploadsConfig(config);
        servlet.setCaptchaConfig(mock(CaptchaConfigService.class));
        servlet.setFieldActionsConfig(mock(FieldActionsConfigService.class));
        return servlet;
    }

    private static void step(FormSubmissionPipeline pipeline, String name, HttpServletRequest req) throws SubmissionException {
        try {
            Method method = req == null
                    ? FormSubmissionPipeline.class.getDeclaredMethod(name)
                    : FormSubmissionPipeline.class.getDeclaredMethod(name, HttpServletRequest.class);
            method.setAccessible(true);
            if (req == null) {
                method.invoke(pipeline);
            } else {
                method.invoke(pipeline, req);
            }
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof SubmissionException refusal) {
                throw refusal;
            }
            throw new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Answer post(FormSubmitServlet servlet, HttpServletRequest req) throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);
        StringWriter out = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(out));
        servlet.doPost(req, response);
        ArgumentCaptor<Integer> status = ArgumentCaptor.forClass(Integer.class);
        verify(response, atLeastOnce()).setStatus(status.capture());
        // read back from the text the browser receives, so that numbers compare as parsed
        return new Answer(status.getValue(), new JSONObject(out.toString()));
    }

    private static Answer post(UploadsConfigService config, HttpServletRequest req) throws Exception {
        return post(servlet(config, (request, uploads, metadata) ->
                FormDataParser.parseAll(request, uploads, metadata, FilenameUtils::getName)), req);
    }

    private record Case(String what, UploadsConfigService config, HttpServletRequest req, int status, String code,
                        String upload) {
    }

    @TestFactory
    Stream<DynamicTest> eachRefusalHasItsCodeStatusAndDetails() throws Exception {
        // Verifies the table of plan change 1: one code per refusal, its HTTP status, and the upload object with what
        // the browser needs (field, file name as sent, limit), next to the {success, errorCode} shape kept as it was.
        UploadsConfigService limits = UploadBodies.limits(FILE_LIMIT, REQUEST_LIMIT, 2, "txt", "pdf");
        UploadsConfigService wideFiles = UploadBodies.limits(REQUEST_LIMIT * 4, REQUEST_LIMIT, 2, "txt", "pdf");
        UploadsConfigService roomy = UploadBodies.limits(FILE_LIMIT, REQUEST_LIMIT, 10, "txt", "pdf");
        byte[] overRequest = UploadBodies.body().file("document", "big.txt", UploadBodies.text((int) REQUEST_LIMIT * 2)).end();
        return Stream.of(
                new Case("a file one byte over the file limit", limits,
                        UploadBodies.declared(UploadBodies.body().file("document", "over.txt",
                                UploadBodies.text((int) FILE_LIMIT + 1)).end()),
                        413, "FMDB-019", "{\"field\":\"document\",\"fileName\":\"over.txt\",\"maxBytes\":1024}"),
                new Case("a declared request over the request limit", wideFiles, UploadBodies.declared(overRequest),
                        413, "FMDB-003", "{\"maxBytes\":8192}"),
                new Case("a chunked request over the request limit", wideFiles, UploadBodies.chunked(overRequest),
                        413, "FMDB-003", "{\"maxBytes\":8192}"),
                new Case("three files where two are allowed", limits,
                        UploadBodies.declared(UploadBodies.body()
                                .file("attachments", "a.txt", UploadBodies.text(10))
                                .file("attachments", "b.txt", UploadBodies.text(10))
                                .file("document", "c.txt", UploadBodies.text(10)).end()),
                        400, "FMDB-021", "{\"maxFiles\":2}"),
                new Case("a file over the lower limit of its field", limits,
                        UploadBodies.declared(UploadBodies.body().file("limited", "over.txt", UploadBodies.text(525)).end()),
                        413, "FMDB-019", "{\"field\":\"limited\",\"fileName\":\"over.txt\",\"maxBytes\":524}"),
                new Case("three files in a field of two", roomy,
                        UploadBodies.declared(UploadBodies.body()
                                .file("limited", "a.txt", UploadBodies.text(10))
                                .file("limited", "b.txt", UploadBodies.text(10))
                                .file("limited", "c.txt", UploadBodies.text(10)).end()),
                        400, "FMDB-020", "{\"field\":\"limited\",\"maxFiles\":2}"),
                new Case("two files in a field that takes one", roomy,
                        UploadBodies.declared(UploadBodies.body()
                                .file("single", "a.txt", UploadBodies.text(10))
                                .file("single", "b.txt", UploadBodies.text(10)).end()),
                        400, "FMDB-020", "{\"field\":\"single\",\"maxFiles\":1}"),
                new Case("a PDF named test.pdf.exe", limits,
                        UploadBodies.declared(UploadBodies.body().file("document", "test.pdf.exe", UploadBodies.PDF).end()),
                        400, "FMDB-010", "{\"field\":\"document\",\"fileName\":\"test.pdf.exe\"}"),
                new Case("random bytes named test.exe.pdf", wideFiles,
                        UploadBodies.declared(UploadBodies.body().file("document", "test.exe.pdf", UploadBodies.RANDOM).end()),
                        400, "FMDB-010", "{\"field\":\"document\",\"fileName\":\"test.exe.pdf\"}"),
                new Case("a broken stream", limits,
                        UploadBodies.declared(UploadBodies.body().file("document", "cut.txt", UploadBodies.text(100)).cut()),
                        400, "FMDB-007", null)
        ).map(each -> dynamicTest(each.what(), () -> {
            Answer answer = post(each.config(), each.req());

            assertEquals(each.status(), answer.status());
            assertFalse(answer.body().getBoolean("success"));
            assertEquals(each.code(), answer.body().getString("errorCode"));
            if (each.upload() == null) {
                assertFalse(answer.body().has("upload"));
            } else {
                assertEquals(new JSONObject(each.upload()).toMap(), answer.body().getJSONObject("upload").toMap());
            }
        }));
    }

    @Test
    void aFileAtTheLimitIsAccepted() throws Exception {
        UploadsConfigService limits = UploadBodies.limits(FILE_LIMIT, REQUEST_LIMIT, 2, "txt");

        Answer answer = post(limits, UploadBodies.declared(UploadBodies.body()
                .file("document", "limit.txt", UploadBodies.text((int) FILE_LIMIT)).end()));

        assertEquals(200, answer.status());
        assertEquals(Map.of("success", true), answer.body().toMap());
    }
}
