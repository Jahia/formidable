package org.jahia.modules.formidable.engine.servlet;

import org.jahia.modules.formidable.engine.config.uploads.UploadsConfigService;
import org.jahia.modules.formidable.engine.files.AllowedTypes;
import org.jahia.modules.formidable.engine.files.FileFieldLimits;

import javax.servlet.ReadListener;
import javax.servlet.ServletInputStream;
import javax.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Random;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real multipart bodies and real file contents for the upload tests: the bytes a browser or a script sends. */
final class UploadBodies {

    static final String BOUNDARY = "----formidableUploadBoundary";
    /** The part limit of {@link #limits}, the shipped default: the tests that bound it set their own. */
    static final int MAX_PARTS = 1000;

    /** A small PDF that Tika knows by its signature. */
    static final byte[] PDF = """
            %PDF-1.4
            1 0 obj
            << /Type /Catalog /Pages 2 0 R >>
            endobj
            2 0 obj
            << /Type /Pages /Kids [] /Count 0 >>
            endobj
            trailer
            << /Root 1 0 R >>
            %%EOF
            """.getBytes(StandardCharsets.US_ASCII);
    /** Bytes with no signature Tika knows: it answers application/octet-stream for them. */
    static final byte[] RANDOM = random();
    /** An OLE2 container header, the family of doc and xls. */
    static final byte[] OLE2 = ole2();
    /** An MP4 of the mp42 brand, which Tika reads as video/mp4. */
    static final byte[] MP4 = mp4("ftypmp42");
    /** The first page of an Ogg Theora stream, which Tika reads as video/theora. */
    static final byte[] OGG_THEORA = oggTheora();
    static final byte[] CSV = "name,age\nAda,36\nGrace,45\n".getBytes(StandardCharsets.UTF_8);
    /** A zip with the entries of a Word document, which Tika reads as an OOXML container. */
    static final byte[] DOCX = ooxml("word/document.xml", "<w:document/>");
    /** A zip with the entries of an Excel workbook, which Tika reads as an OOXML container. */
    static final byte[] XLSX = ooxml("xl/workbook.xml", "<workbook/>");
    /** An MP4 of the isom brand, which Tika reads as QuickTime. */
    static final byte[] MP4_ISOM = mp4("ftypisom");
    /** An EBML header of the webm doctype. */
    static final byte[] WEBM = ebml("webm");
    /** An EBML header of the matroska doctype. */
    static final byte[] MKV = ebml("matroska");

    private UploadBodies() {
    }

    /** A multipart body, part by part. */
    static final class Body {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Body text(String name, String value) {
            write(partHeader(name) + "\r\n\r\n" + value + "\r\n");
            return this;
        }

        Body file(String field, String fileName, byte[] data) {
            write(fileHeader(field, fileName) + "\r\n\r\n");
            out.writeBytes(data);
            write("\r\n");
            return this;
        }

        /** A file part whose own Content-Length header declares its size, which commons-fileupload checks first. */
        Body fileDeclaringItsSize(String field, String fileName, byte[] data) {
            write(fileHeader(field, fileName) + "\r\nContent-Length: " + data.length + "\r\n\r\n");
            out.writeBytes(data);
            write("\r\n");
            return this;
        }

        /** A part of the given type with no boundary of its own: a multipart/mixed part the library cannot split. */
        Body partOfType(String field, String contentType) {
            write(partHeader(field) + "\r\nContent-Type: " + contentType + "\r\n\r\nx\r\n");
            return this;
        }

        /** The boundary and the disposition of a part, up to its name. */
        private static String partHeader(String field) {
            return "--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"" + field + "\"";
        }

        private static String fileHeader(String field, String fileName) {
            return partHeader(field) + "; filename=\"" + fileName + "\"\r\nContent-Type: application/octet-stream";
        }

        /** The body with its closing boundary. */
        byte[] end() {
            write("--" + BOUNDARY + "--\r\n");
            return out.toByteArray();
        }

        /** The body cut short, with no closing boundary: a broken stream. */
        byte[] cut() {
            byte[] bytes = out.toByteArray();
            return Arrays.copyOf(bytes, bytes.length - 10);
        }

        private void write(String text) {
            out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    static Body body() {
        return new Body();
    }

    /** A request whose Content-Length declares its body. */
    static HttpServletRequest declared(byte[] body) throws IOException {
        return request(new ByteArrayInputStream(body), body.length);
    }

    /** A request that declares its body, read from a source that the test reads after the parse to see what was left. */
    static HttpServletRequest declared(ByteArrayInputStream source, int contentLength) throws IOException {
        return request(source, contentLength);
    }

    /** A request sent chunked: no Content-Length, the size is only known by reading. */
    static HttpServletRequest chunked(byte[] body) throws IOException {
        return request(new ByteArrayInputStream(body), -1);
    }

    /** The body refuses a read once closed, as the servlet container's does. */
    private static HttpServletRequest request(ByteArrayInputStream source, int contentLength) throws IOException {
        ServletInputStream stream = new ServletInputStream() {
            private boolean closed;

            @Override
            public int read() throws IOException {
                checkOpen();
                return source.read();
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                checkOpen();
                return source.read(buffer, offset, length);
            }

            @Override
            public void close() {
                closed = true;
            }

            private void checkOpen() throws IOException {
                if (closed) {
                    throw new IOException("Stream closed");
                }
            }

            @Override
            public boolean isFinished() {
                return source.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
                // no-op: synchronous reads only
            }
        };
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getMethod()).thenReturn("POST");
        when(req.getContentType()).thenReturn("multipart/form-data; boundary=" + BOUNDARY);
        when(req.getContentLength()).thenReturn(contentLength);
        when(req.getContentLengthLong()).thenReturn((long) contentLength);
        when(req.getCharacterEncoding()).thenReturn("UTF-8");
        when(req.getInputStream()).thenReturn(stream);
        return req;
    }

    /** The server limits, and the allowed types as the configuration resolves them. */
    static UploadsConfigService limits(long maxFileBytes, long maxRequestBytes, int maxFiles, String... allowedTokens) {
        Set<String> allowed = new LinkedHashSet<>();
        for (String token : allowedTokens) {
            AllowedTypes.resolve(token).ifPresent(allowed::add);
        }
        UploadsConfigService config = mock(UploadsConfigService.class);
        when(config.getUploadMaxFileSizeBytes()).thenReturn(maxFileBytes);
        when(config.getUploadMaxRequestSizeBytes()).thenReturn(maxRequestBytes);
        when(config.getUploadMaxFileCount()).thenReturn(maxFiles);
        when(config.getUploadMaxPartCount()).thenReturn(MAX_PARTS);
        when(config.getUploadAllowedTypes()).thenReturn(allowed);
        return config;
    }

    /** A file field with no accept values of its own: it takes the configuration's allowed types. */
    static FormDataParser.FieldInfo fileField() {
        return fileField(FileFieldLimits.NONE);
    }

    /** A file field with the given upload limits of its own. */
    static FormDataParser.FieldInfo fileField(FileFieldLimits limits) {
        return new FormDataParser.FieldInfo(
                "fmdb:inputFile", false, false, true, false, false, false, false, false, false,
                Set.of(), false, Set.of(), new FormDataParser.FieldConstraints(false, -1, -1, null, null, null), limits
        );
    }

    /** A plain text field. */
    static FormDataParser.FieldInfo textField() {
        return new FormDataParser.FieldInfo(
                "fmdb:inputText", false, false, false, false, false, false, false,
                Set.of(), Set.of(), new FormDataParser.FieldConstraints(false, -1, -1, null, null, null)
        );
    }

    /** Text of a given size, which Tika recognises as plain text by its bytes. */
    static byte[] text(int size) {
        byte[] data = new byte[size];
        Arrays.fill(data, (byte) 'a');
        return data;
    }

    private static byte[] random() {
        byte[] data = new byte[2048];
        new Random(7).nextBytes(data);
        return data;
    }

    private static byte[] ole2() {
        byte[] data = new byte[1024];
        byte[] signature = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};
        System.arraycopy(signature, 0, data, 0, signature.length);
        return data;
    }

    private static byte[] mp4(String brand) {
        byte[] data = new byte[64];
        data[3] = 0x20;
        System.arraycopy(brand.getBytes(StandardCharsets.US_ASCII), 0, data, 4, 8);
        return data;
    }

    private static byte[] ebml(String docType) {
        byte[] data = new byte[64];
        byte[] header = {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, (byte) 0x9F, 0x42, (byte) 0x86, (byte) 0x81, 0x01,
                0x42, (byte) 0x82, (byte) (0x80 | docType.length())};
        System.arraycopy(header, 0, data, 0, header.length);
        System.arraycopy(docType.getBytes(StandardCharsets.US_ASCII), 0, data, header.length, docType.length());
        return data;
    }

    private static byte[] oggTheora() {
        byte[] data = new byte[64];
        System.arraycopy("OggS".getBytes(StandardCharsets.US_ASCII), 0, data, 0, 4);
        data[28] = (byte) 0x80;
        System.arraycopy("theora".getBytes(StandardCharsets.US_ASCII), 0, data, 29, 6);
        return data;
    }

    private static byte[] ooxml(String part, String content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(part));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }
}
