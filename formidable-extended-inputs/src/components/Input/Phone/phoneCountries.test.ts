import { describe, expect, it } from "vitest";
import { countryOrder, hasDialCode, holdsBounds, regionOf, suggestCountry, toCountryCodes } from "./phoneCountries";

const DEFAULT_PATTERN = String.raw`(?=(?:\D*\d){6,15}\D*$)\+?[\d .\(\)\-]+`;
const everyCountry = () => true;
const only =
  (...codes: string[]) =>
  (code: string) =>
    codes.includes(code);

describe("toCountryCodes", () => {
  it("reads the upper-case codes of Jahia's country list, one value or several", () => {
    expect(toCountryCodes("FR")).toEqual(["fr"]);
    expect(toCountryCodes(["DE", "fr", "DE"])).toEqual(["de", "fr"]);
  });

  it("drops what is not a two-letter code", () => {
    expect(toCountryCodes(undefined)).toEqual([]);
    expect(toCountryCodes(["", "FRA", "419", " ch "])).toEqual(["ch"]);
  });
});

describe("regionOf", () => {
  it("gives the region of a language tag", () => {
    expect(regionOf("fr-FR")).toBe("fr");
    expect(regionOf("de_CH")).toBe("ch");
    expect(regionOf("zh-Hant-TW")).toBe("tw");
  });

  it("gives nothing for a language alone or a numeric region", () => {
    expect(regionOf("fr")).toBe("");
    expect(regionOf("es-419")).toBe("");
    expect(regionOf("not a tag")).toBe("");
  });
});

describe("suggestCountry", () => {
  it("suggests the country of the first browser language that names one", () => {
    expect(suggestCountry(["fr", "de-CH", "en-US"], "fr", everyCountry)).toBe("ch");
  });

  it("falls back on the author's default country when no language names a country", () => {
    expect(suggestCountry(["fr", "en"], "be", everyCountry)).toBe("be");
  });

  it("skips a country the author did not allow", () => {
    expect(suggestCountry(["en-US", "fr-FR"], "be", only("fr", "be"))).toBe("fr");
    expect(suggestCountry(["en-US"], "be", only("fr", "be"))).toBe("be");
  });

  it("suggests nothing when neither the languages nor the default give an allowed country", () => {
    expect(suggestCountry(["en-US"], undefined, everyCountry)).toBe("us");
    expect(suggestCountry(["en"], undefined, everyCountry)).toBe("");
    expect(suggestCountry(["en-US"], "de", only("fr"))).toBe("");
  });
});

describe("countryOrder", () => {
  it("puts the suggested country first, then the top countries, each once", () => {
    expect(countryOrder("ch", ["fr", "ch", "de"], everyCountry)).toEqual(["ch", "fr", "de"]);
  });

  it("keeps only the allowed countries, and works with no suggestion", () => {
    expect(countryOrder("", ["fr", "us", "de"], only("fr", "de"))).toEqual(["fr", "de"]);
  });
});

describe("hasDialCode", () => {
  it("accepts a number of an allowed dial code, and any number when no code is set", () => {
    expect(hasDialCode("+41791234567", ["41", "33"])).toBe(true);
    expect(hasDialCode("+4989123456789", ["41", "33"])).toBe(false);
    expect(hasDialCode("+4989123456789", [])).toBe(true);
  });
});

describe("holdsBounds", () => {
  it("accepts an E.164 number under the default pattern, as the server does", () => {
    expect(holdsBounds("+33612345678", DEFAULT_PATTERN)).toBe(true);
    expect(holdsBounds("+4989123456789", DEFAULT_PATTERN)).toBe(true);
  });

  it("refuses a number the author's pattern or length bounds refuse", () => {
    expect(holdsBounds("+33612345678", "[+]41[0-9 ]{9,13}")).toBe(false);
    expect(holdsBounds("+41791234567", "[+]41[0-9 ]{9,13}")).toBe(true);
    expect(holdsBounds("+33612345678", undefined, 14)).toBe(false);
    expect(holdsBounds("+33612345678", undefined, undefined, 10)).toBe(false);
  });
});
