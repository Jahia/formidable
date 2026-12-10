/** A country as intl-tel-input names it: an ISO 3166-1 alpha-2 code in lower case, such as "fr". */
export type CountryCode = string;

const ISO2 = /^[a-z]{2}$/;

/**
 * The countries an author picked, as intl-tel-input reads them. Jahia's `country` choicelist stores
 * upper-case codes ("FR"), one value or several: the codes come back in lower case, each once, in
 * the author's order.
 */
export function toCountryCodes(values: unknown): CountryCode[] {
  const list = Array.isArray(values)
    ? values
    : values === undefined || values === null
      ? []
      : [values];
  const codes: CountryCode[] = [];
  for (const value of list) {
    const code = String(value).trim().toLowerCase();
    if (ISO2.test(code) && !codes.includes(code)) {
      codes.push(code);
    }
  }
  return codes;
}

/**
 * The region of a language tag ("fr-FR" gives "fr"), or "" when the tag names none or a numeric one
 * ("es-419").
 */
export function regionOf(languageTag: string): CountryCode {
  let region: string | undefined;
  try {
    region = new Intl.Locale(languageTag).region;
  } catch {
    region = /^[a-z]{2,3}[-_]([a-z]{2})(?:[-_]|$)/i.exec(languageTag)?.[1];
  }
  const code = (region ?? "").toLowerCase();
  return ISO2.test(code) ? code : "";
}

/**
 * The country the field suggests: the region of the first browser language that names an offered
 * country, then the author's default country when it is offered, else none — the visitor then types
 * the dial code. A language without a region ("fr") suggests nothing: its country is a guess.
 */
export function suggestCountry(
  languages: readonly string[],
  defaultCountry: CountryCode | undefined,
  offered: (code: CountryCode) => boolean,
): CountryCode {
  for (const language of languages) {
    const region = regionOf(language);
    if (region && offered(region)) {
      return region;
    }
  }
  return defaultCountry && offered(defaultCountry) ? defaultCountry : "";
}

/** The head of the country list: the suggested country, then the author's top countries, each once. */
export function countryOrder(
  suggested: CountryCode,
  topCountries: readonly CountryCode[],
  offered: (code: CountryCode) => boolean,
): CountryCode[] {
  const order: CountryCode[] = [];
  for (const code of [suggested, ...topCountries]) {
    if (code && offered(code) && !order.includes(code)) {
      order.push(code);
    }
  }
  return order;
}

/**
 * The digits to show once the trunk prefix the visitor typed is dropped, or null when there is none to drop. The field
 * shows the dial code beside the flag, so "06 12 34 56 78" under +33 becomes "612345678", which intl-tel-input then
 * formats as "6 12 34 56 78". A leading 0 goes as soon as another digit follows it: no number of a country whose
 * prefix is 0 starts with 0, and "00" starts an international number. Another prefix goes once libphonenumber drops
 * it from the E.164 number, when the number is long enough: a Russian 8 can also start a number (8 800…).
 */
export function withoutTrunkPrefix(
  typed: string,
  nationalPrefix: string | null,
  dialCode: string,
  e164: string,
): string | null {
  if (!nationalPrefix || typed.includes("+")) {
    return null;
  }
  const digits = typed.replace(/\D/g, "");
  if (!digits.startsWith(nationalPrefix) || digits.length <= nationalPrefix.length) {
    return null;
  }
  const rest = digits.slice(nationalPrefix.length);
  const dropped = nationalPrefix === "0" ? !rest.startsWith("0") : e164 === `+${dialCode}${rest}`;
  return dropped ? rest : null;
}

/**
 * Whether an E.164 number belongs to one of the allowed dial codes: the codes are prefix-free, so the start of the
 * number names its country code. Countries that share a code (+1, +7) pass together.
 */
export function hasDialCode(value: string, dialCodes: readonly string[]): boolean {
  return dialCodes.length === 0 || dialCodes.some((code) => value.startsWith(`+${code}`));
}

/**
 * Whether the stored number holds the author's bounds: the pattern, read with the `v` flag as the
 * browser reads a `pattern` attribute and anchored as the server anchors it, and the length bounds.
 * The server checks the same value against the same bounds, so the visitor sees the refusal here
 * rather than an error after sending.
 */
export function holdsBounds(
  value: string,
  pattern: string | undefined,
  minLength?: number,
  maxLength?: number,
): boolean {
  if (minLength !== undefined && value.length < minLength) {
    return false;
  }
  if (maxLength !== undefined && value.length > maxLength) {
    return false;
  }
  if (!pattern) {
    return true;
  }
  try {
    return new RegExp(`^(?:${pattern})$`, "v").test(value);
  } catch {
    // A browser without the `v` flag, or a pattern it cannot compile: the server still checks it.
    return true;
  }
}
