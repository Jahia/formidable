package org.jahia.modules.formidable.engine.servlet;

import org.json.JSONObject;

import java.util.stream.LongStream;

/**
 * What the browser needs to explain an upload refusal, carried in the {@code upload} object of the response: the
 * field, the file name as the visitor sent it, and the limit that was broken. Only the parts that apply are written.
 * Never a value of another field.
 *
 * @param field    the declared field whose part is refused, a file or a text field; null for a refusal of the whole
 *                 request, or for a part of a field the form does not declare
 * @param fileName the file's name as sent, without a directory; null when no one file is at fault
 * @param maxBytes the size limit in bytes; -1 when the limit is another one, or for a type refusal
 * @param maxFiles the file count limit; -1 when the limit is another one, or for a type refusal
 * @param maxParts the part count limit; -1 when the limit is another one, or for a type refusal
 */
public record UploadRefusal(String field, String fileName, long maxBytes, int maxFiles, int maxParts) {

    public UploadRefusal {
        long[] limits = {maxBytes, maxFiles, maxParts};
        if (LongStream.of(limits).anyMatch(limit -> limit < -1) || LongStream.of(limits).filter(limit -> limit >= 0).count() > 1) {
            throw new IllegalArgumentException("One limit at most, each -1 or more: maxBytes=" + maxBytes
                    + ", maxFiles=" + maxFiles + ", maxParts=" + maxParts);
        }
    }

    /** A file over its size limit. */
    static UploadRefusal fileTooLarge(String field, String fileName, long maxBytes) {
        return new UploadRefusal(field, fileName, maxBytes, -1, -1);
    }

    /** The request over its size limit. */
    static UploadRefusal requestTooLarge(long maxBytes) {
        return new UploadRefusal(null, null, maxBytes, -1, -1);
    }

    /** More files than a limit allows: in one field when the field is given, else in the request. */
    static UploadRefusal tooManyFiles(String field, int maxFiles) {
        return new UploadRefusal(field, null, -1, maxFiles, -1);
    }

    /** More parts in the request than its limit allows. */
    static UploadRefusal tooManyParts(int maxParts) {
        return new UploadRefusal(null, null, -1, -1, maxParts);
    }

    /** A file whose type the field does not accept. */
    static UploadRefusal fileType(String field, String fileName) {
        return new UploadRefusal(field, fileName, -1, -1, -1);
    }

    JSONObject toJson() {
        JSONObject json = new JSONObject();
        if (field != null) {
            json.put("field", field);
        }
        if (fileName != null) {
            json.put("fileName", fileName);
        }
        if (maxBytes >= 0) {
            json.put("maxBytes", maxBytes);
        }
        if (maxFiles >= 0) {
            json.put("maxFiles", maxFiles);
        }
        if (maxParts >= 0) {
            json.put("maxParts", maxParts);
        }
        return json;
    }
}
