package org.jahia.modules.formidable.quarantine.store;

import java.util.regex.Pattern;

/**
 * The identifier of a held submission in the GraphQL API and the download: its path below the quarantine root of its
 * site, {@code <formId>/YYYY/MM/DD/held-<uuid>}. A caller always reads it below the root of the site of the request,
 * so an identifier of another site names nothing there.
 */
public final class HeldIds {

    /** The characters that a JCR name with no prefix cannot hold, and the braces of an expanded name. */
    private static final String NOT_IN_A_NAME = "/:[]|*{}";
    /** A JCR identifier of a form: no path separator. */
    private static final Pattern FORM_ID = Pattern.compile("[A-Fa-f0-9-]{1,64}");
    /** The path of a held submission below the root, as the store writes it: no other node, no relative segment. */
    private static final Pattern HELD_ID = Pattern.compile(
            "[A-Fa-f0-9-]{1,64}/\\d{4}/\\d{2}/\\d{2}/held-[A-Fa-f0-9-]{36}");

    private HeldIds() {
    }

    /**
     * Whether the value is one plain name of a JCR node, with no prefix: not empty, not {@code .} or {@code ..}, no
     * whitespace at either end, none of {@code / : [ ] | * { }}, no control character and no character that XML
     * refuses. The name of a site node always is, so a site key that passes names one child of {@code /sites}.
     */
    public static boolean isNodeName(String value) {
        return value != null && !value.isEmpty() && !".".equals(value) && !"..".equals(value)
                && value.strip().equals(value) && value.codePoints().allMatch(HeldIds::mayBeInAName);
    }

    private static boolean mayBeInAName(int c) {
        boolean xmlChar = c <= 0xD7FF || (c >= 0xE000 && c <= 0xFFFD) || c >= 0x10000;
        return xmlChar && !Character.isISOControl(c) && NOT_IN_A_NAME.indexOf(c) < 0;
    }

    public static boolean isFormId(String formId) {
        return formId != null && FORM_ID.matcher(formId).matches();
    }

    /** @return the path of the held submission below the root of the site, or {@code null} for any other value */
    public static String pathOf(String siteKey, String id) {
        if (!isNodeName(siteKey) || id == null || !HELD_ID.matcher(id).matches()) {
            return null;
        }
        return QuarantineTree.rootPath(siteKey) + "/" + id;
    }

    /** @return the identifier of the held submission at the path, which lies below the root of the site */
    public static String idOf(String siteKey, String path) {
        String root = QuarantineTree.rootPath(siteKey) + "/";
        if (path == null || !path.startsWith(root)) {
            throw new IllegalArgumentException("Not a path of the quarantine tree of site " + siteKey + ": " + path);
        }
        return path.substring(root.length());
    }
}
