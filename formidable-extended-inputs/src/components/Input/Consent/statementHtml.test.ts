import { describe, expect, it } from "vitest";
import { statementHtml } from "./statementHtml";

const NEW_TAB = 'target="_blank" rel="noopener noreferrer"';

describe("statementHtml", () => {
  it("renders nothing without a statement", () => {
    expect(statementHtml(undefined)).toBe("");
    expect(statementHtml("")).toBe("");
  });

  it("removes the paragraph that wraps a rich text", () => {
    expect(statementHtml("<p>I accept the <strong>terms</strong></p>")).toBe(
      "I accept the <strong>terms</strong>",
    );
  });

  it("opens each link of the statement in a new tab", () => {
    expect(
      statementHtml(
        '<p>I accept the <a href="/terms.html">terms of use</a> and the <a href="https://example.com/privacy">privacy policy</a>.</p>',
      ),
    ).toBe(
      `I accept the <a href="/terms.html" ${NEW_TAB}>terms of use</a> and the <a href="https://example.com/privacy" ${NEW_TAB}>privacy policy</a>.`,
    );
  });

  it("replaces the target and rel the editor already set on a link", () => {
    expect(
      statementHtml('<p><a target="_self" href="/terms.html" rel=\'nofollow\'>terms</a></p>'),
    ).toBe(`<a href="/terms.html" ${NEW_TAB}>terms</a>`);
  });

  it("keeps a Jahia internal link as the render chain rewrites it", () => {
    expect(
      statementHtml(
        '<p><a href="##cms-context##/{mode}/{lang}/sites/s/home/terms.html">terms</a></p>',
      ),
    ).toBe(`<a href="##cms-context##/{mode}/{lang}/sites/s/home/terms.html" ${NEW_TAB}>terms</a>`);
  });

  it("turns the blocks of a rich text into lines of the label", () => {
    expect(statementHtml("<p>First</p>\n<p>&nbsp;</p>\n<p>Second</p>")).toBe("First<br>Second");
    expect(statementHtml("<ul><li>One</li><li>Two</li></ul>")).toBe("One<br>Two");
    expect(statementHtml('<h2 class="title">Terms</h2><p>I accept</p>')).toBe("Terms<br>I accept");
  });

  it("keeps the inline markup of a rich text", () => {
    expect(statementHtml("<p>I <em>accept</em><br>the <u>terms</u></p>")).toBe(
      "I <em>accept</em><br>the <u>terms</u>",
    );
  });

  it("does not take a link or another inline tag for a block", () => {
    expect(statementHtml("<p><abbr>GDPR</abbr> <span>and</span> <s>old</s> <sub>1</sub></p>")).toBe(
      "<abbr>GDPR</abbr> <span>and</span> <s>old</s> <sub>1</sub>",
    );
  });

  it("shows a plain-text statement as text, with its < and &", () => {
    expect(statementHtml("I am over 16 & I accept the <terms> of use")).toBe(
      "I am over 16 &amp; I accept the &lt;terms&gt; of use",
    );
    expect(statementHtml("Age < 18 needs a parent's consent")).toBe(
      "Age &lt; 18 needs a parent's consent",
    );
    expect(statementHtml("Tom &amp; Jerry")).toBe("Tom &amp;amp; Jerry");
  });

  it("renders as HTML a statement typed as HTML in the former text area", () => {
    expect(statementHtml('I accept the <a href="/terms.html">terms</a>')).toBe(
      `I accept the <a href="/terms.html" ${NEW_TAB}>terms</a>`,
    );
  });
});
