/** A country code in lower case, as intl-tel-input writes it: "fr". */
export type CountryCode = string;

const ISO2 = /^[a-z]{2}$/;

export function toCountryCodes(values: unknown): CountryCode[] {
  const codes: CountryCode[] = [];
  for (const value of [values ?? []].flat()) {
    // Jahia's `country` choicelist stores upper-case codes.
    const code = String(value).trim().toLowerCase();
    if (code && !codes.includes(code)) {
      codes.push(code);
    }
  }
  return codes;
}

export function regionOf(languageTag: string): CountryCode {
  let region: string | undefined;
  try {
    region = new Intl.Locale(languageTag).region;
  } catch {
    return "";
  }
  const code = (region ?? "").toLowerCase();
  // A UN M.49 region such as "419" names no country.
  return ISO2.test(code) ? code : "";
}

/** The page language as a BCP 47 tag that `Intl.DisplayNames` accepts, or undefined. */
export function languageTag(locale: string): string | undefined {
  try {
    return Intl.getCanonicalLocales(locale)[0];
  } catch {
    return undefined;
  }
}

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
  // No national number starts with 0 where the prefix is 0; libphonenumber drops another prefix only when it is one.
  const dropped = nationalPrefix === "0" ? !rest.startsWith("0") : e164 === `+${dialCode}${rest}`;
  return dropped ? rest : null;
}

export function hasDialCode(value: string, dialCodes: readonly string[]): boolean {
  // ITU-T E.164 country codes are prefix-free.
  return dialCodes.length === 0 || dialCodes.some((code) => value.startsWith(`+${code}`));
}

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
  // The HTML `pattern` attribute ignores a pattern that does not compile.
  return !pattern || (patternRegExp(pattern)?.test(value) ?? true);
}

/** The pattern as the HTML `pattern` attribute compiles it, or null when it does not compile. */
export function patternRegExp(pattern: string): RegExp | null {
  try {
    // The `v` flag, and a match of the whole value.
    return new RegExp(`^(?:${pattern})$`, "v");
  } catch {
    return null;
  }
}
