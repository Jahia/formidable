import { describe, expect, it } from "vitest";
import { statementHtml } from "./statementHtml";

describe("statementHtml", () => {
  it("keeps a plain-text statement as written", () => {
    expect(statementHtml("I accept the terms of service")).toBe("I accept the terms of service");
  });

  it("turns each block into a line and drops the empty ones", () => {
    expect(
      statementHtml(
        "<p>I accept:</p>\n<p>&nbsp;</p>\n<ul>\n<li>the terms</li>\n<li>the policy</li>\n</ul>",
      ),
    ).toBe("I accept:<br>the terms<br>the policy");
  });

  it("opens each link in a new tab", () => {
    expect(
      statementHtml('<p>I accept the <a href="/terms.html" target="_self">terms</a></p>'),
    ).toBe(
      'I accept the <a target="_blank" rel="noopener noreferrer" href="/terms.html" target="_self">terms</a>',
    );
  });
});
