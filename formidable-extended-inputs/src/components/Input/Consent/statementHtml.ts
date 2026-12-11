// A <label> takes phrasing content only, so each block of a rich text becomes a line.

const ATTRIBUTES = String.raw`(?:[^<>"']|"[^"]*"|'[^']*')*`;

const BLOCKS =
  "address|article|blockquote|caption|dd|div|dl|dt|figcaption|figure|footer|h[1-6]|header|hr|li|ol|p|pre|section|table|tbody|td|tfoot|th|thead|tr|ul";
const INLINES = "a|abbr|b|br|code|em|i|img|mark|q|s|small|span|strong|sub|sup|u";

const tagOf = (names: string, flags: string) =>
  new RegExp(String.raw`<\/?(?:${names})\b${ATTRIBUTES}\/?>`, flags);

const RICH_TEXT_TAG = tagOf(`${BLOCKS}|${INLINES}`, "i");
const BLOCK_TAG = tagOf(BLOCKS, "gi");
const ANY_TAG = tagOf("[a-z][a-z0-9]*", "gi");
const LINK_OPEN_TAG = new RegExp(String.raw`<a\b(${ATTRIBUTES})>`, "gi");
const ATTRIBUTE = /([^\s"'>/=]+)(?:\s*=\s*("[^"]*"|'[^']*'|[^\s"'>]+))?/g;
const LINE_EDGES = /^(?:\s|&nbsp;|&#160;|<br\s*\/?>)+|(?:\s|&nbsp;|&#160;|<br\s*\/?>)+$/gi;
const COMMENT = /<!--[\s\S]*?-->/g;
const SPACE =
  /&(?:nbsp|ensp|emsp|thinsp|#160|#8194|#8195|#8201|#8203|#x0*a0|#x0*200[239b]);|\u200b/gi;
const IMAGE = /<img\b/i;
const IMAGE_WITH_ALT = /<img\b[^>]*\salt\s*=\s*(?:"[^"]*\S[^"]*"|'[^']*\S[^']*'|[^\s"'>]+)/i;
const REL_TOKEN = /^[a-z0-9._:-]+$/i;
// An e-mail address, a phone number or an anchor of the page: the form stays open.
const SAME_PAGE_HREF = /^\s*(?:mailto:|tel:|#(?!#))/i;

const escapeText = (text: string) =>
  text.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");

const hasText = (html: string) =>
  html.replace(COMMENT, "").replace(ANY_TAG, "").replace(SPACE, " ").trim() !== "";

// A new tab keeps the answers that the visitor already typed in the form.
const linkOpenTag = (attributes: string) => {
  const kept: string[] = [];
  const rel = new Set(["noopener", "noreferrer"]);
  let href = "";
  for (const [attribute, name, quoted = ""] of attributes.matchAll(ATTRIBUTE)) {
    const value = quoted.replace(/^(["'])([\s\S]*)\1$/, "$2");
    switch (name.toLowerCase()) {
      case "target":
        break;
      case "rel":
        value
          .split(/\s+/)
          .forEach((token) => REL_TOKEN.test(token) && rel.add(token.toLowerCase()));
        break;
      case "href":
        href = value;
        kept.push(attribute);
        break;
      default:
        kept.push(attribute);
    }
  }
  const target = SAME_PAGE_HREF.test(href) ? "" : ' target="_blank"';
  return `<a${kept.map((attribute) => ` ${attribute}`).join("")}${target} rel="${[...rel].join(" ")}">`;
};

export function statementHtml(statement: string | undefined): string {
  if (!statement) {
    return "";
  }
  if (!RICH_TEXT_TAG.test(statement)) {
    return escapeText(statement.trim());
  }
  const html = statement
    .split(BLOCK_TAG)
    .map((line) => line.replace(LINE_EDGES, ""))
    .filter((line) => hasText(line) || IMAGE.test(line))
    .join("<br>")
    .replace(LINK_OPEN_TAG, (_tag, attributes: string) => linkOpenTag(attributes));
  // A text, or an image whose alt text names the checkbox.
  return hasText(html) || IMAGE_WITH_ALT.test(html) ? html : "";
}
