package org.jahia.modules.formidable.quarantine.digest;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * The e-mail of one digest: a subject, a plain text body and an HTML body. Every dynamic value of the HTML body is
 * escaped, the titles of the site and of the forms included: an editor wrote them. Only {@link #write} builds one, so the
 * subject never holds a line break.
 *
 * @param subject the subject, with no line break
 * @param text    the plain text body
 * @param html    the HTML body
 */
record DigestMail(String subject, String text, String html) {

    static final String SUBJECT = "formidableQuarantine.digest.subject";
    static final String SUBJECT_ONE = "formidableQuarantine.digest.subject.one";
    static final String INTRO = "formidableQuarantine.digest.intro";
    static final String INTRO_ONE = "formidableQuarantine.digest.intro.one";
    static final String FORM = "formidableQuarantine.digest.form";
    static final String RECEIVED = "formidableQuarantine.digest.received";
    static final String REASON = "formidableQuarantine.digest.reason";
    static final String MORE = "formidableQuarantine.digest.more";
    static final String MORE_ONE = "formidableQuarantine.digest.more.one";
    static final String LINK = "formidableQuarantine.digest.link";
    static final String FOOTER = "formidableQuarantine.digest.footer";

    private static final DateTimeFormatter RECEIVED_AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'")
            .withZone(ZoneOffset.UTC);
    private static final String NONE = "-";
    private static final String CELL = "<td style=\"padding:4px 8px;border-bottom:1px solid #ddd\">";
    private static final String HEAD = "<th style=\"padding:4px 8px;text-align:left;border-bottom:1px solid #999\">";

    /**
     * Writes the digest.
     *
     * @param site    the site, for its title and its language
     * @param entries the submissions the digest lists, at most the cap
     * @param total   how many submissions entered review in the pass, the listed ones included
     * @param link    the absolute URL of the manager screen of the site, or {@code null} for a digest with no link
     * @param texts   the texts of the module
     * @throws IllegalArgumentException when {@code total} is below the number of entries
     */
    static DigestMail write(DigestSite site, List<DigestEntry> entries, int total, String link, DigestTexts texts) {
        if (total < entries.size()) {
            throw new IllegalArgumentException("a digest of " + total + " submissions lists " + entries.size());
        }
        Locale language = site.language();
        String count = String.valueOf(total);
        int left = total - entries.size();
        String more = String.valueOf(left);
        String subject = fill(texts.text(total == 1 ? SUBJECT_ONE : SUBJECT, language), site.title(), count, more)
                .replaceAll("[\\r\\n\\t]+", " ");
        String intro = texts.text(total == 1 ? INTRO_ONE : INTRO, language);

        StringBuilder text = new StringBuilder(fill(intro, site.title(), count, more)).append("\n\n");
        StringBuilder html = new StringBuilder("<p>")
                .append(fill(escape(intro), escape(site.title()), count, more))
                .append("</p>\n<table style=\"border-collapse:collapse\"><thead>");
        row(html, HEAD, texts.text(FORM, language), texts.text(RECEIVED, language), texts.text(REASON, language));
        html.append("</thead><tbody>\n");
        for (DigestEntry entry : entries) {
            String received = entry.receivedAt() == null ? NONE : RECEIVED_AT.format(entry.receivedAt());
            String reason = entry.reason() == null ? NONE : entry.reason();
            text.append("- ").append(entry.formTitle()).append(" | ").append(received).append(" | ").append(reason)
                    .append('\n');
            row(html, CELL, entry.formTitle(), received, reason);
        }
        html.append("</tbody></table>\n");
        if (left > 0) {
            String moreText = texts.text(left == 1 ? MORE_ONE : MORE, language);
            text.append(fill(moreText, site.title(), count, more)).append('\n');
            html.append("<p>").append(fill(escape(moreText), escape(site.title()), count, more)).append("</p>\n");
        }
        if (link != null) {
            text.append('\n').append(texts.text(LINK, language)).append(": ").append(link).append('\n');
            html.append("<p><a href=\"").append(escape(link)).append("\">").append(escape(texts.text(LINK, language)))
                    .append("</a></p>\n");
        }
        text.append('\n').append(texts.text(FOOTER, language)).append('\n');
        html.append("<p style=\"color:#666\">").append(escape(texts.text(FOOTER, language))).append("</p>\n");
        return new DigestMail(subject, text.toString(), html.toString());
    }

    /** One row of the table: each value escaped, in a cell that opens as the given tag and closes as its name. */
    private static void row(StringBuilder html, String open, String... values) {
        String close = open.startsWith("<th") ? "</th>" : "</td>";
        html.append("<tr>");
        for (String value : values) {
            html.append(open).append(escape(value)).append(close);
        }
        html.append("</tr>\n");
    }

    /**
     * Puts the count, the number of submissions left out and the site in place of {count}, {more} and {site}: the site
     * last, so that a title that holds a placeholder stays as the editor wrote it.
     */
    private static String fill(String template, String site, String count, String more) {
        return template.replace("{count}", count).replace("{more}", more).replace("{site}", site);
    }

    /** Escapes a value for an HTML element or a quoted attribute. */
    static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder escaped = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            switch (c) {
                case '&' -> escaped.append("&amp;");
                case '<' -> escaped.append("&lt;");
                case '>' -> escaped.append("&gt;");
                case '"' -> escaped.append("&quot;");
                case '\'' -> escaped.append("&#39;");
                default -> escaped.append(c);
            }
        }
        return escaped.toString();
    }
}
