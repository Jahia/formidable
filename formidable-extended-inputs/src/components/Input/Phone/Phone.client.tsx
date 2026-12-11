import { type ComponentProps, useEffect, useRef, useState } from "react";
import { flushSync } from "react-dom";
import type { Iso2, Iti, UiTranslations } from "intl-tel-input";
import {
  countryOrder,
  hasDialCode,
  holdsBounds,
  languageTag,
  patternRegExp,
  suggestCountry,
  toCountryCodes,
  withoutTrunkPrefix,
} from "./phoneCountries";

const PREFILL_EVENT = "formidable:prefill";
const RESET_EVENT = "formidable:reset";

interface PrefillDetail {
  value?: unknown;
  then?: "readOnly" | "hidden";
}

// intl-tel-input types every `locale/*` file as its index module.
const texts = (module: Promise<unknown>) => module as Promise<{ default: UiTranslations }>;
const UI_TRANSLATIONS: Record<string, () => Promise<{ default: UiTranslations }>> = {
  de: () => texts(import("intl-tel-input/locale/de")),
  es: () => texts(import("intl-tel-input/locale/es")),
  fr: () => texts(import("intl-tel-input/locale/fr")),
  it: () => texts(import("intl-tel-input/locale/it")),
  nl: () => texts(import("intl-tel-input/locale/nl")),
  pt: () => texts(import("intl-tel-input/locale/pt")),
};

type VisibleInputAttributes = Omit<
  ComponentProps<"input">,
  "name" | "type" | "pattern" | "minLength" | "maxLength" | "defaultValue" | "value"
>;

interface PhoneInputProps {
  name: string;
  defaultValue?: string;
  locale: string;
  defaultCountry?: string;
  topCountries?: string[];
  allowedCountries?: string[];
  pattern?: string;
  minLength?: number;
  maxLength?: number;
  invalidMessage: string;
  noCountryMessage: string;
  inputAttributes: VisibleInputAttributes;
}

export default function PhoneInput({
  name,
  defaultValue,
  locale,
  defaultCountry,
  topCountries,
  allowedCountries,
  pattern,
  minLength,
  maxLength,
  invalidMessage,
  noCountryMessage,
  inputAttributes,
}: PhoneInputProps) {
  const telRef = useRef<HTMLInputElement>(null);
  const mirrorRef = useRef<HTMLInputElement>(null);
  // React restores `name` from its props after each change event, so the swap goes through its state.
  const [selectorStarted, setSelectorStarted] = useState(false);

  useEffect(() => {
    const tel = telRef.current;
    const mirror = mirrorRef.current;
    if (!tel || !mirror) {
      return;
    }
    const listeners = new AbortController();
    let iti: Iti | null = null;
    let disposed = false;
    let answeredByVisitor = false;
    tel.addEventListener(
      "input",
      (event) => {
        if (event.isTrusted) {
          answeredByVisitor = true;
        }
      },
      { signal: listeners.signal },
    );

    const start = async () => {
      const language = locale.split("-")[0];
      const [{ default: intlTelInput }, utils, translations] = await Promise.all([
        import("intl-tel-input"),
        import("intl-tel-input/utils"),
        UI_TRANSLATIONS[language]?.().catch((error: unknown) => {
          console.warn(
            `formidable-extended-inputs: the ${language} texts of the phone field did not load`,
            error,
          );
          return null;
        }) ?? Promise.resolve(null),
      ]);
      if (disposed) {
        return;
      }
      const countries = new Map(
        intlTelInput.getAllCountries().map((country) => [country.iso2 as string, country]),
      );
      const isKnown = (code: string): code is Iso2 => countries.has(code);
      const configured = toCountryCodes(allowedCountries);
      const allowed = configured.filter(isKnown);
      const unlisted = [
        ...configured,
        ...toCountryCodes(defaultCountry),
        ...toCountryCodes(topCountries),
      ].filter((code) => !isKnown(code));
      if (unlisted.length > 0) {
        console.warn(
          "formidable-extended-inputs: the phone field ignores countries that intl-tel-input does not list",
          unlisted,
        );
      }
      if (pattern && !patternRegExp(pattern)) {
        console.warn(
          "formidable-extended-inputs: the phone field ignores a pattern that does not compile",
          pattern,
        );
      }
      if (configured.length > 0 && allowed.length === 0) {
        throw new Error("intl-tel-input lists none of the allowed countries");
      }
      const offered = (code: string) =>
        isKnown(code) && (allowed.length === 0 || allowed.includes(code));
      const allowedDialCodes = allowed.flatMap((code) => countries.get(code)?.dialCode ?? []);
      const languages = navigator.languages?.length ? navigator.languages : [navigator.language];
      const suggestion = suggestCountry(languages, toCountryCodes(defaultCountry)[0], offered);
      const suggested: Iso2 | "" = isKnown(suggestion) ? suggestion : "";
      const countryNameLocale = languageTag(locale);

      // Before the window load event, intl-tel-input attaches the rules only once it fires.
      await intlTelInput.attachUtils(() => Promise.resolve(utils));
      if (disposed) {
        return;
      }
      // intl-tel-input cuts the formatted number to the maxlength of the plain input.
      tel.removeAttribute("maxlength");
      const written = tel.value;
      const instance = intlTelInput(tel, {
        initialCountry: suggested,
        countryOrder: countryOrder(suggested, toCountryCodes(topCountries), offered).filter(
          isKnown,
        ),
        onlyCountries: allowed.length > 0 ? allowed : null,
        countrySearch: false,
        separateDialCode: true,
        strictMode: true,
        formatAsYouType: true,
        allowedNumberTypes: null,
        ...(countryNameLocale ? { countryNameLocale } : {}),
        uiTranslations: translations?.default ?? {},
        loadUtils: () => Promise.resolve(utils),
        containerClass: "fmdbext-phone-iti",
      });
      iti = instance;
      await instance.promise;
      if (disposed) {
        return;
      }
      // intl-tel-input prefers a value attribute that starts with + to a number written before it started.
      if (written !== (tel.getAttribute("value") ?? "")) {
        instance.setNumber(written);
      }

      const message = () =>
        instance.getSelectedCountry()
          ? tel.getAttribute("data-fmdb-msg-pattern-mismatch") || invalidMessage
          : noCountryMessage;
      const stored = () => (tel.value.trim() ? instance.getNumber("E164") || tel.value.trim() : "");
      const validate = (value: string) => {
        const valid =
          value === "" ||
          (instance.isValidNumber() === true &&
            hasDialCode(value, allowedDialCodes) &&
            holdsBounds(value, pattern, minLength, maxLength));
        tel.setCustomValidity(valid ? "" : message());
      };
      const sync = () => {
        const value = stored();
        validate(value);
        if (mirror.value === value) {
          return false;
        }
        mirror.value = value;
        return true;
      };
      const dropTrunkPrefix = () => {
        const country = countries.get(instance.getSelectedCountry()?.iso2 ?? "");
        if (!country) {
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
      const wrapper = () => mirror.closest<HTMLElement>("[data-fmdb-node-name]");
      const hide = (holder: HTMLElement) => {
        holder.dataset.fmdbPrefilled = "hidden";
        holder.style.display = "none";
        holder.setAttribute("aria-hidden", "true");
      };
      const clearPrefillMarks = () => {
        const holder = wrapper();
        if (holder) {
          delete holder.dataset.fmdbPrefilled;
          holder.style.removeProperty("display");
          holder.removeAttribute("aria-hidden");
        }
      };

      tel.addEventListener(
        "input",
        () => {
          if (!dropTrunkPrefix()) {
            sync();
          }
        },
        { signal: listeners.signal },
      );
      tel.addEventListener("countrychange", sync, { signal: listeners.signal });
      // intl-tel-input cuts a pasted number to the longest number of the selected country, before it reads the dial code.
      tel.addEventListener(
        "paste",
        (event) => {
          const pasted = event.clipboardData?.getData("text").trim() ?? "";
          if (!pasted.startsWith("+") || tel.readOnly) {
            return;
          }
          event.preventDefault();
          answeredByVisitor ||= event.isTrusted;
          instance.setNumber(`+${pasted.replace(/\D/g, "")}`);
          tel.dispatchEvent(new Event("input", { bubbles: true }));
        },
        { signal: listeners.signal },
      );

      mirror.addEventListener(
        PREFILL_EVENT,
        (event) => {
          const detail: PrefillDetail = (event as CustomEvent<PrefillDetail>).detail ?? {};
          const value = detail.value;
          const usable =
            (typeof value === "string" || typeof value === "number") && String(value).trim() !== "";
          const applies = usable && !answeredByVisitor;
          if (applies) {
            instance.setNumber(String(value));
          }
          if (sync()) {
            announce();
          }
          if (!applies) {
            return;
          }
          const holder = wrapper();
          if (detail.then === "readOnly") {
            instance.setReadonly(true);
            if (holder) {
              holder.dataset.fmdbPrefilled = "readonly";
            }
          } else if (detail.then === "hidden" && holder && tel.checkValidity()) {
            hide(holder);
          }
        },
        { signal: listeners.signal },
      );

      // Dispatched once the browser has restored the defaults, before the prefill script fills the form again.
      tel.form?.addEventListener(
        RESET_EVENT,
        () => {
          answeredByVisitor = false;
          instance.setReadonly(false);
          clearPrefillMarks();
          if (suggested) {
            instance.setSelectedCountry(suggested);
          }
          instance.setNumber(defaultValue ?? "");
          if (sync()) {
            announce();
          }
        },
        { signal: listeners.signal },
      );

      const typed = tel.value.trim();
      sync();
      // eslint-disable-next-line @eslint-react/dom/no-flush-sync -- a change event before the commit would restore the names
      flushSync(() => setSelectorStarted(true));
      // A prefill that came before the selector judged the plain input, with its pattern.
      const prefilled = wrapper()?.dataset.fmdbPrefilled;
      if (prefilled === "readonly") {
        instance.setReadonly(true);
      } else if (prefilled === "hidden" && !tel.checkValidity()) {
        clearPrefillMarks();
      }
      if (mirror.value !== typed) {
        announce();
      }
    };

    start().catch((error: unknown) => {
      console.warn(
        "formidable-extended-inputs: the country selector of the phone field did not start",
        error,
      );
      listeners.abort();
      tel.setCustomValidity("");
      if (iti) {
        const number = iti.getNumber();
        iti.destroy();
        iti = null;
        if (number) {
          tel.value = number;
        }
      }
      if (maxLength !== undefined) {
        tel.setAttribute("maxlength", String(maxLength));
      }
      if (!disposed) {
        setSelectorStarted(false);
      }
    });

    return () => {
      disposed = true;
      listeners.abort();
      iti?.destroy();
    };
    // The props come from the server and never change on the page.
  }, []);

  return (
    <div className="fmdbext-phone-control">
      <input
        ref={telRef}
        type="tel"
        {...inputAttributes}
        name={selectorStarted ? undefined : name}
        pattern={selectorStarted ? undefined : pattern}
        minLength={selectorStarted ? undefined : minLength}
        maxLength={selectorStarted ? undefined : maxLength}
        defaultValue={defaultValue}
      />
      {/* No defaultValue: React would write it back over the number on a render. */}
      <input ref={mirrorRef} type="hidden" name={selectorStarted ? name : undefined} />
    </div>
  );
}
