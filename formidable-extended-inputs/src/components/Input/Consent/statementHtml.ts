// A <label> takes phrasing content only, so each block of the rich text becomes a line.
const BLOCK_TAG =
  /<\/?(?:address|article|blockquote|caption|dd|div|dl|dt|figcaption|figure|footer|h[1-6]|header|hr|li|ol|p|pre|section|table|tbody|td|tfoot|th|thead|tr|ul)\b[^>]*>/gi;
const EMPTY_LINE = /^(?:\s|&nbsp;|&#160;|<br\s*\/?>)*$/i;

// The first target of a tag wins, so a link opens in a new tab and the visitor keeps the typed answers.
export const statementHtml = (statement: string) =>
  statement
    .split(BLOCK_TAG)
    .filter((line) => !EMPTY_LINE.test(line))
    .join("<br>")
    .replace(/<a\b/gi, '<a target="_blank" rel="noopener noreferrer"');
