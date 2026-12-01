package org.jahia.modules.formidable.quarantine.files;

import java.nio.charset.StandardCharsets;

/**
 * The {@code Content-Disposition} of a download, as RFC 6266 writes it: always {@code attachment}, with a quoted
 * ASCII {@code filename} and a UTF-8 {@code filename*} (RFC 8187). The name of a held file comes from the submitter: the
 * control characters, the bidi controls and the path separators are removed, and the name is cut to
 * {@value #MAX_LENGTH} characters.
 */
final class ContentDisposition {

    /** The name of a file whose name holds nothing once cleaned. */
    static final String FALLBACK = "file";
    static final int MAX_LENGTH = 200;
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private ContentDisposition() {
    }

    /** @return the header value for the original name of the file, {@code null} or not */
    static String attachment(String fileName) {
        String clean = clean(fileName);
        return "attachment; filename=\"" + ascii(clean) + "\"; filename*=UTF-8''" + percentEncoded(clean);
    }

    /** The name with no control character, no bidi control and no path separator, cut, and never empty. */
    static String clean(String fileName) {
        if (fileName == null) {
            return FALLBACK;
        }
        StringBuilder clean = new StringBuilder();
        fileName.codePoints()
                .filter(point -> !isRemoved(point))
                .limit(MAX_LENGTH)
                .forEach(clean::appendCodePoint);
        String trimmed = clean.toString().trim();
        return trimmed.isEmpty() || ".".equals(trimmed) || "..".equals(trimmed) ? FALLBACK : trimmed;
    }

    private static boolean isRemoved(int point) {
        return Character.isISOControl(point) || point == '/' || point == '\\' || isBidiControl(point);
    }

    /** The marks and the embeddings, overrides and isolates of the bidi algorithm: they can hide the extension. */
    private static boolean isBidiControl(int point) {
        return point == 0x200E || point == 0x200F || point == 0x061C
                || (point >= 0x202A && point <= 0x202E) || (point >= 0x2066 && point <= 0x2069);
    }

    /**
     * The quoted fallback: a printable ASCII character, else {@code _}; a quote and a percent sign become {@code _} too,
     * since some agents decode {@code %XX} there (RFC 6266, appendix D).
     */
    static String ascii(String clean) {
        StringBuilder ascii = new StringBuilder();
        clean.codePoints().forEach(point -> ascii.append(isKeptInTheFallback(point) ? (char) point : '_'));
        return ascii.toString();
    }

    private static boolean isKeptInTheFallback(int point) {
        return point >= 0x20 && point < 0x7F && point != '"' && point != '%';
    }

    /** The RFC 8187 value: each UTF-8 byte outside attr-char as {@code %XX}. */
    static String percentEncoded(String clean) {
        StringBuilder encoded = new StringBuilder();
        for (byte one : clean.getBytes(StandardCharsets.UTF_8)) {
            int b = one & 0xFF;
            if (isAttrChar(b)) {
                encoded.append((char) b);
            } else {
                encoded.append('%').append(HEX[b >> 4]).append(HEX[b & 0x0F]);
            }
        }
        return encoded.toString();
    }

    private static boolean isAttrChar(int b) {
        return (b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9')
                || "!#$&+-.^_`|~".indexOf(b) >= 0;
    }
}
