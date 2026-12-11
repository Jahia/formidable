// A <label> takes phrasing content only, so each block with content becomes a line.

const ATTRIBUTES = String.raw`(?:[^<>"']|"[^"]*"|'[^']*')*`;

const BLOCKS =
  "address|article|blockquote|caption|dd|div|dl|dt|figcaption|figure|footer|h[1-6]|header|hr|li|ol|p|pre|section|table|tbody|td|tfoot|th|thead|tr|ul";
const FORMATS = "a|abbr|b|br|code|em|i|mark|q|s|small|span|strong|sub|sup|u";

const tagOf = (names: string, flags: string) =>
  new RegExp(String.raw`<\/?(?:${names})\b${ATTRIBUTES}\/?>`, flags);

const RICH_TEXT_TAG = tagOf(`${BLOCKS}|${FORMATS}|img`, "i");
const BLOCK_TAG = tagOf(BLOCKS, "gi");
const FORMAT_TAG = tagOf(FORMATS, "gi");
const ANY_TAG = tagOf("[a-z][a-z0-9]*", "gi");
const LINK_OPEN_TAG = new RegExp(String.raw`<a\b(${ATTRIBUTES})>`, "gi");
const IMAGE_TAG = new RegExp(String.raw`<img\b(${ATTRIBUTES})>`, "gi");
const ATTRIBUTE = /([^\s"'>/=]+)(?:\s*=\s*("[^"]*"|'[^']*'|[^\s"'>]+))?/g;
const COMMENT = /<!--[\s\S]*?-->/g;
const SPACES = String.raw`&(?:nbsp|ensp|emsp|thinsp|#160|#8194|#8195|#8201|#8203|#x0*a0|#x0*200[239b]);|\u200b`;
const SPACE = new RegExp(SPACES, "gi");
// A space, a break, or a formatting element that holds only spaces.
const BLANK = String.raw`(?:\s|${SPACES}|<br\s*\/?>|<(${FORMATS})\b${ATTRIBUTES}>(?:\s|${SPACES})*<\/\1\s*>)`;
const LEADING_BLANKS = new RegExp(String.raw`^${BLANK}+`, "i");
const TRAILING_BLANKS = new RegExp(String.raw`${BLANK}+$`, "i");
const REL_TOKEN = /^[a-z0-9._:-]+$/i;
// An e-mail address, a phone number or an anchor of the page: the form stays open.
const SAME_PAGE_HREF = /^\s*(?:mailto:|tel:|#(?!#))/i;

const escapeText = (text: string) =>
  text.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");

const attributesOf = (attributes: string) =>
  [...attributes.matchAll(ATTRIBUTE)].map(([attribute, name, quoted = ""]) => ({
    attribute,
    name: name.toLowerCase(),
    value: quoted.replace(/^(["'])([\s\S]*)\1$/, "$2"),
  }));

const withoutMarkup = (html: string, tags: RegExp) =>
  html.replace(COMMENT, "").replace(tags, "").replace(SPACE, " ").trim();

const hasText = (html: string) => withoutMarkup(html, ANY_TAG) !== "";

// An image, a video or another element is content, and an empty <strong> is not.
const hasContent = (html: string) => withoutMarkup(html, FORMAT_TAG) !== "";

const altTexts = (html: string) =>
  [...html.replace(COMMENT, "").matchAll(IMAGE_TAG)]
    .map(([, attributes]) => attributesOf(attributes).find(({ name }) => name === "alt")?.value)
    .join(" ");

// A new tab keeps the answers that the visitor already typed in the form.
const linkOpenTag = (attributes: string) => {
  const kept: string[] = [];
  const rel = new Set(["noopener", "noreferrer"]);
  let href = "";
  for (const { attribute, name, value } of attributesOf(attributes)) {
    switch (name) {
      case "target":
        break;
      case "rel":
        for (const token of value.split(/\s+/)) {
          if (REL_TOKEN.test(token)) {
            rel.add(token.toLowerCase());
          }
        }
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
    .map((line) => line.replace(LEADING_BLANKS, "").replace(TRAILING_BLANKS, ""))
    .filter(hasContent)
    .join("<br>")
    .replace(LINK_OPEN_TAG, (_tag, attributes: string) => linkOpenTag(attributes));
  // The checkbox takes its accessible name from the text of its label and the alt text of its images.
  return hasText(html) || hasText(altTexts(html)) ? html : "";
}
