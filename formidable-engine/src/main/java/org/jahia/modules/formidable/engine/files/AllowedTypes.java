package org.jahia.modules.formidable.engine.files;

import org.apache.tika.Tika;
import org.apache.tika.mime.MediaType;
import org.apache.tika.mime.MediaTypeRegistry;
import org.apache.tika.mime.MimeType;
import org.apache.tika.mime.MimeTypeException;
import org.apache.tika.mime.MimeTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The one reading of the file types a file field accepts, shared by the view that renders the field and the parser
 * that receives its files, so that the visitor is never offered a type the server refuses.
 * <p>
 * A token is a MIME type ({@code application/pdf}), a wildcard ({@code image/*}) or an extension ({@code docx} or
 * {@code .docx}), which Apache Tika's registry turns into its MIME type. The administrator's list is what every file
 * field may accept: a field that declares none accepts the whole list, a field that declares some keeps those the
 * list still allows. An empty result accepts no file at all — never every file.
 */
public final class AllowedTypes {

    private static final Logger log = LoggerFactory.getLogger(AllowedTypes.class);
    private static final Tika TIKA = new Tika();
    private static final MimeTypes MIME_TYPES = MimeTypes.getDefaultMimeTypes();
    private static final MediaTypeRegistry REGISTRY = MIME_TYPES.getMediaTypeRegistry();
    /** What Tika answers for a name it knows nothing of. */
    private static final String UNKNOWN = "application/octet-stream";
    /** The one token that lets any file through: the administrator's "any file", which holds whatever Tika adds. */
    public static final String ANY_FILE = "*/*";
    /** The top-level types whose kinds are codecs inside a container, the one case a file's name cannot tell. */
    private static final Set<String> MEDIA = Set.of("audio", "video");
    private static final Pattern MIME_TYPE = Pattern.compile("[a-z0-9][a-z0-9!#$&^_.+-]*/(\\*|[a-z0-9][a-z0-9!#$&^_.+-]*)");
    private static final Pattern EXTENSION = Pattern.compile("[a-z0-9][a-z0-9_+-]*");

    private AllowedTypes() {
    }

    /**
     * A token as the MIME type or wildcard it stands for, lower-cased — an alias as its canonical type, the one Tika
     * detects a file as —; empty for a blank token, a malformed one or an extension Tika does not know.
     */
    public static Optional<String> resolve(String token) {
        String value = token == null ? "" : token.trim().toLowerCase(Locale.ROOT);
        if (ANY_FILE.equals(value)) {
            return Optional.of(ANY_FILE);
        }
        if (value.contains("/")) {
            if (!MIME_TYPE.matcher(value).matches()) {
                return Optional.empty();
            }
            // An alias as the type Tika detects: audio/x-wav is audio/vnd.wave, text/xml is application/xml.
            return Optional.of(value.endsWith("/*") ? value : REGISTRY.normalize(MediaType.parse(value)).toString());
        }
        String extension = value.startsWith(".") ? value.substring(1) : value;
        if (!EXTENSION.matcher(extension).matches()) {
            return Optional.empty();
        }
        String detected = TIKA.detect("file." + extension);
        return detected == null || UNKNOWN.equals(detected) ? Optional.empty() : Optional.of(detected);
    }

    /**
     * What a field accepts: its own tokens restricted to the allowed types, or every allowed type when it declares
     * none. A wildcard the list does not allow as such keeps the allowed types it covers. A token the list no longer
     * allows is dropped — the contributor's choice stays in the content, it is only no longer honoured — with a
     * warning naming the field when one is given: the field's view names its node on every render; the parser gives
     * none, the field name it knows coming from the request.
     *
     * @param accept  the field's tokens, as stored
     * @param allowed the administrator's types, already resolved
     * @param field   the field's node path, for the warning; null for no warning
     */
    public static Set<String> forField(Collection<String> accept, Set<String> allowed, String field) {
        Set<String> result = new LinkedHashSet<>();
        if (accept == null || accept.stream().allMatch(token -> token == null || token.isBlank())) {
            result.addAll(allowed);
            return Collections.unmodifiableSet(result);
        }
        accept.stream().filter(token -> token != null && !token.isBlank()).forEach(token -> {
            Optional<String> type = resolve(token);
            Set<String> kept = type.map(resolved -> kept(resolved, allowed)).orElse(Set.of());
            if (kept.isEmpty() && field != null) {
                log.warn("[AllowedTypes] Field '{}' accepts '{}', {}: ignored", field, token,
                        type.isEmpty() ? "which is not a file type" : "which the uploads configuration does not allow");
            }
            result.addAll(kept);
        });
        return Collections.unmodifiableSet(result);
    }

    /** Of one resolved token, what the allowed types let through: itself, or the allowed types a wildcard covers. */
    private static Set<String> kept(String type, Set<String> allowed) {
        if (permits(type, allowed)) {
            return Set.of(type);
        }
        if (!type.endsWith("/*")) {
            return Set.of();
        }
        String prefix = type.substring(0, type.length() - 1);
        Set<String> covered = new LinkedHashSet<>();
        allowed.stream().filter(each -> each.startsWith(prefix) && !each.endsWith("/*")).sorted().forEach(covered::add);
        return covered;
    }

    /**
     * Whether the allowed types let a MIME type through: listed as is, covered by a wildcard of its top-level type, or
     * by {@value #ANY_FILE}. No allowed type lets nothing through. A wildcard is let through only by itself or
     * {@value #ANY_FILE}.
     */
    public static boolean permits(String type, Set<String> allowed) {
        if (type == null) {
            return false;
        }
        int slash = type.indexOf('/');
        return allowed.contains(ANY_FILE) || allowed.contains(type)
                || slash > 0 && allowed.contains(type.substring(0, slash) + "/*");
    }

    /**
     * What a contributor may pick for a file field: the allowed types, and — where they hold {@value #ANY_FILE},
     * which is never offered, a field without types already accepting anything — a wildcard for each top-level type
     * of Tika's registry (application, audio, image, text, video… ten in Tika 3.3.2), so that a field can still be
     * narrowed. Sorted.
     */
    public static Set<String> choices(Set<String> allowed) {
        Set<String> choices = new TreeSet<>(allowed);
        if (choices.remove(ANY_FILE)) {
            REGISTRY.getTypes().forEach(type -> choices.add(type.getType() + "/*"));
        }
        return Collections.unmodifiableSet(choices);
    }

    /**
     * Whether the allowed types let an uploaded file through: its detected type is permitted ({@link #permits}), or —
     * for audio and video only — it is what Tika's registry calls a specialization of the type the file's name stands
     * for, when that type is listed as is. The content names the codec where the name names the container: an Ogg
     * video, {@code .ogv}, is detected {@code video/theora}, which Tika declares a kind of {@code video/ogg}; an Opus
     * track in {@code .oga} is {@code audio/opus}, a kind of {@code audio/ogg}. Anywhere else "a kind of" means
     * "readable as" and would widen the list — an XHTML page is a kind of {@code application/xml}, a jar or a
     * macro-enabled document a kind of {@code application/zip} —, so every other type is matched exactly. The name's
     * type must be listed itself, not through a wildcard, and share the detected type's top-level type.
     *
     * {@link #checkUpload} applies the same codec rule to the kinds of a name; this form of it keeps its tests.
     *
     * @param detected the type Tika detected from the file's content
     * @param fileName the file's name, whose extension says what the visitor meant to send
     */
    static boolean permitsFile(String detected, String fileName, Set<String> allowed) {
        if (permits(detected, allowed)) {
            return true;
        }
        if (detected == null || fileName == null) {
            return false;
        }
        return isCodecOf(detected, TIKA.detect(fileName), allowed);
    }

    /** Whether a detected audio or video type is a kind of a container type listed as is: the codec of {@link #permitsFile}. */
    private static boolean isCodecOf(String detected, String named, Set<String> allowed) {
        if (named == null || !isMedia(named) || !allowed.contains(named) || !sameTopLevel(detected, named)) {
            return false;
        }
        MediaType type = MediaType.parse(detected);
        return type != null && REGISTRY.isSpecializationOf(type, MediaType.parse(named));
    }

    /** Why the type check refuses an uploaded file; each reason is logged, never shown to the visitor. */
    public enum Refusal {
        NO_TYPE("the field accepts no file type"),
        EXTENSION("its last extension is not one of the field's types"),
        CONTENT("its content is not one of the field's types"),
        UNKNOWN_CONTENT("its content has no signature Apache Tika knows, and the field's types have one");

        private final String reason;

        Refusal(String reason) {
            this.reason = reason;
        }

        public String reason() {
            return reason;
        }
    }

    /**
     * The outcome of {@link #checkUpload}: the type the file is stored as, or why it is refused.
     *
     * @param type    the MIME type of an accepted file; null when refused
     * @param refusal why the file is refused; null when accepted
     */
    public record Verdict(String type, Refusal refusal) {
        public Verdict {
            if ((type == null) == (refusal == null)) {
                throw new IllegalArgumentException("A verdict is a type or a refusal: type=" + type + ", refusal=" + refusal);
            }
        }

        static Verdict accepted(String type) {
            return new Verdict(type, null);
        }

        static Verdict refused(Refusal refusal) {
            return new Verdict(null, refusal);
        }
    }

    /**
     * Whether an uploaded file passes a field whose allowed types are given: its content and its last extension must
     * both match them. {@value #ANY_FILE} lets every file through. Otherwise:
     * <ol>
     * <li>The name must end with an extension of an allowed type — Tika's list, the one the browser receives — or with
     * an extension whose type a wildcard allows. The case does not count. These types are the kinds the name may
     * stand for.</li>
     * <li>The type is detected from the content alone, the name giving no hint, so a name never overrides a content
     * Tika knows: a PDF named {@code test.pdf.exe} fails the first step, and random bytes named {@code test.exe.pdf}
     * are read as {@code application/octet-stream}, which the last step refuses.</li>
     * <li>The content passes when its type is the family of a kind the name stands for: a zip or OLE2 container for
     * docx, xlsx, doc and xls, Matroska for webm and mkv, QuickTime for some mp4, plain text for csv. The content gives
     * the family, the name the kind, as Tika's registry declares it. The file is stored as the kind.</li>
     * <li>Otherwise the content passes when its type is allowed, or is the codec of a listed audio or video container
     * ({@link #isCodecOf}). The file is stored as the content's type.</li>
     * <li>Content with no known signature, {@code application/octet-stream}, passes only for a kind that has no
     * signature and no family in Tika's registry: its extension is the only thing that can tell it. Plain text and
     * CSV are not such kinds: Tika recognises text, so random bytes named {@code .txt} or {@code .csv} are
     * refused.</li>
     * </ol>
     *
     * @param data     the file's content
     * @param fileName the file's name, whose last extension is read
     * @param allowed  what the field accepts ({@link #forField})
     */
    public static Verdict checkUpload(byte[] data, String fileName, Set<String> allowed) {
        if (allowed.isEmpty()) {
            return Verdict.refused(Refusal.NO_TYPE);
        }
        if (allowed.contains(ANY_FILE)) {
            return Verdict.accepted(TIKA.detect(data, fileName));
        }
        Set<String> kinds = kindsOfName(fileName, allowed);
        if (kinds.isEmpty()) {
            return Verdict.refused(Refusal.EXTENSION);
        }
        String content = TIKA.detect(data);
        if (UNKNOWN.equals(content)) {
            return kinds.stream().filter(AllowedTypes::hasNoSignature).findFirst()
                    .map(Verdict::accepted).orElse(Verdict.refused(Refusal.UNKNOWN_CONTENT));
        }
        // the kind first: plain text named .csv is stored as text/csv
        Optional<String> kind = kinds.stream().filter(each -> isFamilyOf(content, each)).findFirst();
        if (kind.isPresent()) {
            return Verdict.accepted(kind.get());
        }
        if (permits(content, allowed) || kinds.stream().anyMatch(each -> isCodecOf(content, each, allowed))) {
            return Verdict.accepted(content);
        }
        return Verdict.refused(Refusal.CONTENT);
    }

    /**
     * The allowed types a file's name may stand for: those with an extension the name ends with, compared without
     * case, and the type of its last extension when a wildcard allows it. Empty for a name with no extension.
     */
    static Set<String> kindsOfName(String fileName, Set<String> allowed) {
        Set<String> kinds = new LinkedHashSet<>();
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return kinds;
        }
        for (String type : allowed) {
            if (extensionsOf(type).stream().anyMatch(name::endsWith)) {
                kinds.add(type);
            }
        }
        String named = TIKA.detect("file" + name.substring(dot));
        if (!UNKNOWN.equals(named) && permits(named, allowed)) {
            kinds.add(named);
        }
        return kinds;
    }

    /** Tika's extensions of a type, lower-cased, with their dot; none for a wildcard or a type Tika does not know. */
    private static Set<String> extensionsOf(String type) {
        if (type.endsWith("/*")) {
            return Set.of();
        }
        try {
            MimeType mime = MIME_TYPES.getRegisteredMimeType(type);
            if (mime == null) {
                return Set.of();
            }
            Set<String> extensions = new LinkedHashSet<>();
            mime.getExtensions().forEach(extension -> extensions.add(extension.toLowerCase(Locale.ROOT)));
            return extensions;
        } catch (MimeTypeException e) {
            return Set.of();
        }
    }

    /** Whether a detected content type is a family the kind belongs to, as Tika's registry declares it. */
    private static boolean isFamilyOf(String content, String kind) {
        MediaType family = MediaType.parse(content);
        MediaType type = MediaType.parse(kind);
        return family != null && type != null && REGISTRY.isSpecializationOf(type, family);
    }

    /**
     * Whether Tika can recognise neither a type nor a family of it from content: no magic of its own, and no parent
     * but {@code application/octet-stream}. Plain text has a detector, CSV has plain text for its family.
     */
    static boolean hasNoSignature(String kind) {
        try {
            MimeType mime = MIME_TYPES.getRegisteredMimeType(kind);
            MediaType parent = REGISTRY.getSupertype(MediaType.parse(kind));
            return mime != null && !mime.hasMagic() && (parent == null || MediaType.OCTET_STREAM.equals(parent));
        } catch (MimeTypeException e) {
            return false;
        }
    }

    private static boolean isMedia(String type) {
        int slash = type.indexOf('/');
        return slash > 0 && MEDIA.contains(type.substring(0, slash));
    }

    private static boolean sameTopLevel(String one, String other) {
        int slash = one.indexOf('/');
        return slash > 0 && other.startsWith(one.substring(0, slash + 1));
    }
}
