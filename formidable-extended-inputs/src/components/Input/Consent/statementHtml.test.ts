import { describe, expect, it } from "vitest";
import { statementHtml } from "./statementHtml";

const NEW_TAB = 'target="_blank" rel="noopener noreferrer"';

describe("statementHtml", () => {
  it("renders nothing without a statement", () => {
    expect(statementHtml(undefined)).toBe("");
    expect(statementHtml("")).toBe("");
  });

  it("renders nothing for a rich text with no text, so the checkbox keeps a name", () => {
    expect(statementHtml("<p>&nbsp;</p>")).toBe("");
    expect(statementHtml("<p><br></p>")).toBe("");
    expect(statementHtml("<p><strong>&nbsp;</strong></p>")).toBe("");
    expect(statementHtml('<p><a href="/terms.html"></a></p>')).toBe("");
    expect(statementHtml("<p>&#xa0;&ensp;&#8203;</p>")).toBe("");
    expect(
      statementHtml(
        "<p>&emsp;&thinsp;&#8194;&#8195;&#8201;&#x2002;&#x2003;&#x2009;&#x200B;\u200b</p>",
      ),
    ).toBe("");
    expect(statementHtml("<p><!-- I accept --></p>")).toBe("");
    expect(statementHtml('<p><img src="/logo.png"></p>')).toBe("");
    expect(statementHtml('<p><img src="/logo.png" alt=" "></p>')).toBe("");
    expect(statementHtml('<p><img alt="" src="/logo.png"></p>')).toBe("");
    expect(statementHtml('<p><img alt=" " src="/logo.png"></p>')).toBe("");
    expect(statementHtml('<p><img src="/logo.png" alt="&nbsp;"></p>')).toBe("");
    expect(statementHtml('<p><!-- <img src="/logo.png" alt="Logo"> --></p>')).toBe("");
    expect(statementHtml('<p><img src="/logo.png" alt=""><!-- <img alt="Logo"> --></p>')).toBe("");
  });

  it("drops a block with no text, so it leaves no empty line", () => {
    expect(statementHtml("<p>I accept</p><p><strong>&nbsp;</strong></p>")).toBe("I accept");
    expect(statementHtml("<p>A</p><p><strong>&nbsp;</strong></p><p>B</p>")).toBe("A<br>B");
    expect(statementHtml('<p>I accept</p><p><img src="/logo.png" alt=""></p>')).toBe(
      'I accept<br><img src="/logo.png" alt="">',
    );
    expect(statementHtml('<p>I accept</p><p><iframe src="/video.html"></iframe></p>')).toBe(
      'I accept<br><iframe src="/video.html"></iframe>',
    );
  });

  it("keeps an image, which names the checkbox through its alt text", () => {
    expect(statementHtml('<p><img src="/logo.png" alt="Logo"></p>')).toBe(
      '<img src="/logo.png" alt="Logo">',
    );
    expect(statementHtml("<p><img src='/logo.png' alt='Logo'></p>")).toBe(
      "<img src='/logo.png' alt='Logo'>",
    );
    expect(statementHtml("<p><img src=/logo.png alt=Logo></p>")).toBe(
      "<img src=/logo.png alt=Logo>",
    );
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

  it("replaces the target of a link and keeps the rel tokens of its author", () => {
    expect(
      statementHtml(
        '<p><a target="_self" href="/terms.html" rel=\'nofollow Sponsored\'>terms</a></p>',
      ),
    ).toBe(
      '<a href="/terms.html" target="_blank" rel="noopener noreferrer nofollow sponsored">terms</a>',
    );
  });

  it("keeps the other attributes of a link as written", () => {
    expect(
      statementHtml(
        '<p><a href="/terms.html" title="Opens in target=new window" data-note=\'a rel="b c\'>terms</a></p>',
      ),
    ).toBe(
      `<a href="/terms.html" title="Opens in target=new window" data-note='a rel="b c' ${NEW_TAB}>terms</a>`,
    );
  });

  it("opens no new tab for an e-mail address, a phone number or an anchor of the page", () => {
    expect(
      statementHtml(
        '<p><a href="mailto:dpo@example.com">DPO</a>, <a href="tel:+33100000000">call</a>, <a href="#terms">terms</a></p>',
      ),
    ).toBe(
      '<a href="mailto:dpo@example.com" rel="noopener noreferrer">DPO</a>, <a href="tel:+33100000000" rel="noopener noreferrer">call</a>, <a href="#terms" rel="noopener noreferrer">terms</a>',
    );
  });

  it("reads the attributes of a link in any case and form", () => {
    expect(statementHtml("<p><A HREF=/terms.html?a=b download>terms</A></p>")).toBe(
      `<a HREF=/terms.html?a=b download ${NEW_TAB}>terms</A>`,
    );
    expect(statementHtml('<p><a href="MAILTO:dpo@example.com">DPO</a></p>')).toBe(
      '<a href="MAILTO:dpo@example.com" rel="noopener noreferrer">DPO</a>',
    );
    expect(
      statementHtml('<p><A HREF="MAILTO:dpo@example.com" TARGET=_self REL=nofollow>DPO</A></p>'),
    ).toBe('<a HREF="MAILTO:dpo@example.com" rel="noopener noreferrer nofollow">DPO</A>');
  });

  it("keeps only the rel tokens that are names", () => {
    expect(
      statementHtml('<p><a href="/terms.html" rel=\'x" onmouseover="alert(1)\'>terms</a></p>'),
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
    expect(statementHtml("<address>I accept</address>")).toBe("I accept");
    expect(statementHtml("<table><tr><td>A</td><td>B</td></tr></table>")).toBe("A<br>B");
    expect(statementHtml("<blockquote><p>Quote</p></blockquote>")).toBe("Quote");
    expect(statementHtml("<p>A</p><hr><p>B</p>")).toBe("A<br>B");
  });

  it("drops the line breaks and spaces at the edges of a line, so the required mark follows the text", () => {
    expect(statementHtml("<p>I accept<br>&nbsp;</p>")).toBe("I accept");
    expect(statementHtml("<p><br>I accept <br/></p>")).toBe("I accept");
    expect(statementHtml("<p>I accept<br>&#xa0;</p>")).toBe("I accept");
    expect(statementHtml("<p>I accept<br><strong>&nbsp;</strong></p>")).toBe("I accept");
    expect(statementHtml("<p><em> </em><br>I accept</p>")).toBe("I accept");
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
