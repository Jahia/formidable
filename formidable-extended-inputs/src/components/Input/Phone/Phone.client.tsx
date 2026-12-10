import { type ComponentProps, useEffect, useRef } from "react";
import type { Iso2, Iti, UiTranslations } from "intl-tel-input";
import {
  countryOrder,
  hasDialCode,
  holdsBounds,
  suggestCountry,
  toCountryCodes,
  withoutTrunkPrefix,
} from "./phoneCountries";

// Dispatched on the hidden mirror by a script that prefills the form (formidable-jexperience-engine): the island
// takes the profile's number from the event, as the range slider of formidable-elements does.
const PREFILL_EVENT = "formidable:prefill";

// The interface texts of the country selector (its button and list labels) in the languages intl-tel-input ships.
// English is built in. Each loads on its own, only on a page in that language.
// The package types every `locale/*` file as its index; each file exports its texts as its default.
const texts = (module: Promise<unknown>) => module as Promise<{ default: UiTranslations }>;
const UI_TRANSLATIONS: Record<string, () => Promise<{ default: UiTranslations }>> = {
  de: () => texts(import("intl-tel-input/locale/de")),
  es: () => texts(import("intl-tel-input/locale/es")),
  fr: () => texts(import("intl-tel-input/locale/fr")),
  it: () => texts(import("intl-tel-input/locale/it")),
  nl: () => texts(import("intl-tel-input/locale/nl")),
  pt: () => texts(import("intl-tel-input/locale/pt")),
};

interface PhoneInputProps {
  name: string;
  defaultValue?: string;
  /** The page language as a BCP 47 tag ("fr-FR"): it names the countries in the list. */
  locale: string;
  defaultCountry?: string;
  topCountries?: string[];
  allowedCountries?: string[];
  checkFormat: boolean;
  /** The stored pattern and length bounds, which the server checks on the stored number. */
  pattern?: string;
  minLength?: number;
  maxLength?: number;
  /** The text shown when the number is not valid for its country; the author's pattern message wins. */
  invalidMessage: string;
  /** All input attributes are computed server-side and must stay serialisable (no handlers). */
  inputAttributes: ComponentProps<"input">;
}

/**
 * The phone field with a country selector (formidable#159, phase 2). intl-tel-input shows the flag
 * and the dial code beside the visible input, keeps digits only, and formats the number with the
 * spaces of its country. Once it has started, the hidden mirror takes the field's name and holds
 * the number in E.164 (+33612345678): what the form posts, what the conditional logic reads and
 * what a prefill writes. Until then, without JavaScript or when the library fails to load, the
 * visible input keeps the name and the field is the plain phone input. React renders both inputs
 * once and never again, since intl-tel-input moves the visible one into its own wrapper.
 */
export default function PhoneInput({
  name,
  defaultValue,
  locale,
  defaultCountry,
  topCountries,
  allowedCountries,
  checkFormat,
  pattern,
  minLength,
  maxLength,
  invalidMessage,
  inputAttributes,
}: PhoneInputProps) {
  const telRef = useRef<HTMLInputElement>(null);
  const mirrorRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    const tel = telRef.current;
    const mirror = mirrorRef.current;
    if (!tel || !mirror) {
      return;
    }
    const listeners = new AbortController();
    let resetTimer: ReturnType<typeof setTimeout> | undefined;
    let iti: Iti | null = null;
    let disposed = false;

    const start = async () => {
      const language = locale.split("-")[0];
      const [{ default: intlTelInput }, translations] = await Promise.all([
        import("intl-tel-input"),
        UI_TRANSLATIONS[language]?.().catch(() => null) ?? Promise.resolve(null),
      ]);
      if (disposed) {
        return;
      }
      const countries = new Map(
        intlTelInput.getAllCountries().map((country) => [country.iso2 as string, country]),
      );
      const known = new Set<string>(countries.keys());
      const allowed = toCountryCodes(allowedCountries).filter((code) => known.has(code));
      const offered = (code: string) =>
        known.has(code) && (allowed.length === 0 || allowed.includes(code));
      // A number typed with the dial code of a country off the list is refused, not only the list narrowed.
      const allowedDialCodes = intlTelInput
        .getAllCountries()
        .filter((country) => allowed.includes(country.iso2))
        .map((country) => country.dialCode);
      const languages = navigator.languages?.length ? navigator.languages : [navigator.language];
      const suggested = suggestCountry(languages, toCountryCodes(defaultCountry)[0], offered);

      const instance = intlTelInput(tel, {
        // The codes are the ones intl-tel-input lists (`known`), so they are its Iso2 values.
        initialCountry: suggested as Iso2 | "",
        countryOrder: countryOrder(suggested, toCountryCodes(topCountries), offered) as Iso2[],
        onlyCountries: allowed.length > 0 ? (allowed as Iso2[]) : null,
        // No search box: a letter typed in the open list moves to the first country with that name.
        countrySearch: false,
        separateDialCode: true,
        strictMode: true,
        formatAsYouType: true,
        // A contact number of any kind (mobile, landline, toll-free, VoIP) is a valid answer.
        allowedNumberTypes: null,
        countryNameLocale: locale,
        uiTranslations: translations?.default ?? {},
        loadUtils: () => import("intl-tel-input/utils"),
        containerClass: "fmdbext-phone-iti",
      });
      iti = instance;
      // The number rules load after the page: until then the mirror keeps the server's value.
      const rulesLoaded = await instance.promise.then(
        () => true,
        () => false,
      );
      if (disposed) {
        return;
      }

      const message = () => tel.getAttribute("data-fmdb-msg-pattern-mismatch") || invalidMessage;
      // The value the form posts: E.164 once the rules are there, the visitor's text otherwise.
      const stored = () => {
        if (!tel.value.trim()) {
          return "";
        }
        return (rulesLoaded && instance.getNumber("E164")) || tel.value.trim();
      };
      const validate = (value: string) => {
        const valid =
          value === "" ||
          !checkFormat ||
          !rulesLoaded ||
          (instance.isValidNumber() === true &&
            hasDialCode(value, allowedDialCodes) &&
            holdsBounds(value, pattern, minLength, maxLength));
        tel.setCustomValidity(valid ? "" : message());
      };
      // Runs on the visible input before the form hears the event, so the logic and the validation read the
      // new mirror. Returns whether the mirror changed.
      const sync = () => {
        const value = stored();
        validate(value);
        if (mirror.value === value) {
          return false;
        }
        mirror.value = value;
        return true;
      };
      // The dial code shows beside the flag, so a trunk prefix the visitor typed goes, and intl-tel-input formats the
      // rest with the spaces of its country on the input event sent here. Returns whether it dropped one.
      const dropTrunkPrefix = () => {
        const country = countries.get(instance.getSelectedCountry()?.iso2 ?? "");
        if (!rulesLoaded || !country) {
          return false;
        }
        const rest = withoutTrunkPrefix(
          tel.value,
          country.nationalPrefix,
          country.dialCode,
          instance.getNumber("E164"),
        );
        if (rest === null) {
          return false;
        }
        const focused = document.activeElement === tel;
        const caret = tel.selectionStart ?? tel.value.length;
        const dropped = tel.value.replace(/\D/g, "").length - rest.length;
        const digitsBeforeCaret = tel.value.slice(0, caret).replace(/\D/g, "").length;
        tel.value = rest;
        if (focused) {
          const position = Math.max(0, digitsBeforeCaret - dropped);
          tel.setSelectionRange(position, position);
        }
        tel.dispatchEvent(new Event("input", { bubbles: true }));
        return true;
      };
      const announce = () => {
        mirror.dispatchEvent(new Event("input", { bubbles: true }));
        mirror.dispatchEvent(new Event("change", { bubbles: true }));
      };

      let answeredByVisitor = false;
      // Typing, a paste, an autofill, and the input event intl-tel-input sends when the country changes.
      tel.addEventListener(
        "input",
        (event) => {
          if (event.isTrusted) {
            answeredByVisitor = true;
          }
          // The input event sent for the shorter number syncs the mirror.
          if (!dropTrunkPrefix()) {
            sync();
          }
        },
        { signal: listeners.signal },
      );
      tel.addEventListener("countrychange", sync, { signal: listeners.signal });

      const wrapper = () => mirror.closest<HTMLElement>("[data-fmdb-node-name]");
      // The prefill script wrote the profile's number into the mirror before telling the island: an answer the
      // visitor gave stays, any other value goes through intl-tel-input, which finds its country and formats it.
      mirror.addEventListener(
        PREFILL_EVENT,
        (event) => {
          const detail = (event as CustomEvent<{ value?: unknown; then?: string }>).detail ?? {};
          const value = detail.value;
          const usable =
            (typeof value === "string" || typeof value === "number") && String(value).trim() !== "";
          if (answeredByVisitor || !usable) {
            if (sync()) {
              announce();
            }
            return;
          }
          instance.setNumber(String(value));
          if (sync()) {
            announce();
          }
          const holder = wrapper();
          if (detail.then === "readOnly") {
            instance.setReadonly(true);
            if (holder) {
              holder.dataset.fmdbPrefilled = "readonly";
            }
          } else if (detail.then === "hidden" && holder && tel.checkValidity()) {
            holder.dataset.fmdbPrefilled = "hidden";
            holder.style.display = "none";
            holder.setAttribute("aria-hidden", "true");
          }
        },
        { signal: listeners.signal },
      );

      // A reset brings back the author's default value and the suggested country. The browser restores the
      // visible input after the reset event, so the island waits for the end of the task.
      tel.form?.addEventListener(
        "reset",
        () => {
          clearTimeout(resetTimer);
          resetTimer = setTimeout(() => {
            if (disposed) {
              return;
            }
            answeredByVisitor = false;
            instance.setReadonly(false);
            const holder = wrapper();
            if (holder) {
              delete holder.dataset.fmdbPrefilled;
              holder.style.removeProperty("display");
              holder.removeAttribute("aria-hidden");
            }
            instance.setNumber(defaultValue ?? "");
            if (!defaultValue && suggested) {
              instance.setSelectedCountry(suggested as Iso2);
            }
            sync();
            tel.setCustomValidity("");
          }, 0);
        },
        { signal: listeners.signal },
      );

      // The visible input posted the field until here; the mirror takes over with the number in E.164.
      const typed = tel.value.trim();
      sync();
      tel.removeAttribute("name");
      mirror.name = name;
      if (mirror.value !== typed) {
        announce();
      }
    };

    start().catch(() => {
      // Without intl-tel-input the visible input keeps the name: the field stays the plain phone input.
    });

    return () => {
      disposed = true;
      clearTimeout(resetTimer);
      listeners.abort();
      iti?.destroy();
      if (mirror.name) {
        mirror.removeAttribute("name");
        tel.name = name;
      }
    };
    // The props come from the server and never change on the page.
  }, []);

  return (
    <div className="fmdbext-phone-control">
      <input ref={telRef} type="tel" name={name} {...inputAttributes} defaultValue={defaultValue} />
      <input ref={mirrorRef} type="hidden" defaultValue={defaultValue ?? ""} />
    </div>
  );
}
