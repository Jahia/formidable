import { describe, expect, it } from "vitest";
import {
  countryOrder,
  hasDialCode,
  holdsBounds,
  languageTag,
  patternRegExp,
  regionOf,
  suggestCountry,
  toCountryCodes,
  withoutTrunkPrefix,
} from "./phoneCountries";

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

  it("drops the empty values", () => {
    expect(toCountryCodes(undefined)).toEqual([]);
    expect(toCountryCodes(null)).toEqual([]);
    expect(toCountryCodes(["", " ch "])).toEqual(["ch"]);
  });
});

describe("regionOf", () => {
  it("gives the region of a language tag", () => {
    expect(regionOf("fr-FR")).toBe("fr");
    expect(regionOf("zh-Hant-TW")).toBe("tw");
  });

  it("gives nothing for a language alone or a numeric region", () => {
    expect(regionOf("fr")).toBe("");
    expect(regionOf("es-419")).toBe("");
    expect(regionOf("not a tag")).toBe("");
  });
});

describe("languageTag", () => {
  it("keeps a BCP 47 tag, with its script", () => {
    expect(languageTag("fr-FR")).toBe("fr-FR");
    expect(languageTag("sr-Latn-RS")).toBe("sr-Latn-RS");
  });

  it("gives nothing for what Intl refuses, such as the Java form of a script locale", () => {
    expect(languageTag("sr-RS-#Latn")).toBeUndefined();
    expect(languageTag("")).toBeUndefined();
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

describe("withoutTrunkPrefix", () => {
  it("drops a leading 0 as soon as another digit follows it", () => {
    expect(withoutTrunkPrefix("0", "0", "33", "+330")).toBeNull();
    expect(withoutTrunkPrefix("06", "0", "33", "+3306")).toBe("6");
    expect(withoutTrunkPrefix("06 12 34 56 78", "0", "33", "+33612345678")).toBe("612345678");
  });

  it("keeps a number with no trunk prefix, an international 00 and a number typed with +", () => {
    expect(withoutTrunkPrefix("0612345678", null, "39", "+390612345678")).toBeNull();
    expect(withoutTrunkPrefix("612345678", "0", "33", "+33612345678")).toBeNull();
    expect(withoutTrunkPrefix("0033612345678", "0", "33", "+330033612345678")).toBeNull();
    expect(withoutTrunkPrefix("+33 6 12", "0", "33", "+33612")).toBeNull();
  });

  it("drops another prefix only once libphonenumber drops it", () => {
    expect(withoutTrunkPrefix("8800", "8", "7", "+78800")).toBeNull();
    expect(withoutTrunkPrefix("89123456789", "8", "7", "+79123456789")).toBe("9123456789");
    expect(withoutTrunkPrefix("8001234567", "8", "7", "+78001234567")).toBeNull();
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

  it("refuses a number with too few or too many digits under the default pattern", () => {
    expect(holdsBounds("+12345", DEFAULT_PATTERN)).toBe(false);
    expect(holdsBounds("+1234567890123456", DEFAULT_PATTERN)).toBe(false);
  });

  it("leaves a pattern that does not compile to the server, as the browser does", () => {
    expect(holdsBounds("+33612345678", "(")).toBe(true);
  });

  it("refuses a number the author's pattern or length bounds refuse", () => {
    expect(holdsBounds("+33612345678", "[+]41[0-9 ]{9,13}")).toBe(false);
    expect(holdsBounds("+41791234567", "[+]41[0-9 ]{9,13}")).toBe(true);
    expect(holdsBounds("+33612345678", undefined, 14)).toBe(false);
    expect(holdsBounds("+33612345678", undefined, undefined, 10)).toBe(false);
  });
});

describe("patternRegExp", () => {
  it("matches the whole value, as the HTML pattern attribute does", () => {
    expect(patternRegExp("[+]41[0-9]{9}")?.test("+41791234567")).toBe(true);
    expect(patternRegExp("[+]41[0-9]{9}")?.test("+417912345678")).toBe(false);
  });

  it("gives null for a pattern that the v flag refuses, such as a parenthesis in a class", () => {
    expect(patternRegExp("[0-9()]+")).toBeNull();
  });
});
