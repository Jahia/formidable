// The statement renders inside the checkbox <label>, whose content model is
// phrasing only. A rich text wraps its text in blocks (<p>, a list, a heading):
// each block becomes a line of the label, joined by <br>.
// A value stored before the statement became a rich text is plain text: it
// holds no tag of a rich text, and renders escaped.

const ATTRIBUTES = String.raw`(?:[^<>"']|"[^"]*"|'[^']*')*`;

// The tags a rich text editor writes. A plain text that holds one of them was
// typed as HTML in the former text area, and renders as HTML.
const RICH_TEXT_TAG = new RegExp(
  String.raw`<\/?(?:a|abbr|b|blockquote|br|code|div|em|figcaption|figure|h[1-6]|hr|i|img|li|mark|ol|p|pre|q|s|small|span|strong|sub|sup|table|tbody|td|th|thead|tr|u|ul)\b${ATTRIBUTES}\/?>`,
  "i",
);

const BLOCK_TAG = new RegExp(
  String.raw`<\/?(?:address|article|blockquote|caption|dd|div|dl|dt|figcaption|figure|footer|h[1-6]|header|hr|li|ol|p|pre|section|table|tbody|td|tfoot|th|thead|tr|ul)\b${ATTRIBUTES}\/?>`,
  "gi",
);

const LINK_OPEN_TAG = new RegExp(String.raw`<a\b(${ATTRIBUTES})>`, "gi");

const TARGET_OR_REL = /\s(?:target|rel)\s*=\s*(?:"[^"]*"|'[^']*'|[^\s"'>]+)/gi;

const EMPTY_LINE = /^(?:\s|&nbsp;|&#160;|<br\s*\/?>)*$/i;

const escapeText = (text: string) =>
  text.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");

// The HTML of the statement inside the label: inline content only, each link
// opening in a new tab so the visitor keeps the answers already typed.
// Example: `<p>I accept the <a href="/terms">terms</a></p>` gives
// `I accept the <a href="/terms" target="_blank" rel="noopener noreferrer">terms</a>`.
export function statementHtml(statement: string | undefined): string {
  if (!statement) {
    return "";
  }
  if (!RICH_TEXT_TAG.test(statement)) {
    return escapeText(statement.trim());
  }
  return statement
    .split(BLOCK_TAG)
    .map((line) => line.trim())
    .filter((line) => !EMPTY_LINE.test(line))
    .join("<br>")
    .replace(
      LINK_OPEN_TAG,
      (_tag, attributes: string) =>
        `<a${attributes.replace(TARGET_OR_REL, "").trimEnd()} target="_blank" rel="noopener noreferrer">`,
    );
}
