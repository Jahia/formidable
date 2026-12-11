import { AddResources, buildModuleFileUrl, Island, jahiaComponent } from "@jahia/javascript-modules-library";
import { useTranslation } from "react-i18next";
import { type TextValidationMessageProps, validationDataAttributes } from "@jahia/formidable-library";
import { HelpText, helpTextId } from "@jahia/formidable-library";
import itiStyles from "intl-tel-input/styles?url";
import "./phone.css";
import PhoneInput from "./Phone.client";

interface PhoneProps extends TextValidationMessageProps {
  "jcr:title"?: string;
  "helpText"?: string;
  "placeholder"?: string;
  "defaultValue"?: string;
  "countrySelector"?: boolean;
  "defaultCountry"?: string;
  "topCountries"?: string[];
  "allowedCountries"?: string[];
  "checkFormat"?: boolean;
  "pattern"?: string;
  "minLength"?: number;
  "maxLength"?: number;
  "autocomplete"?: string;
  "required"?: boolean;
}

jahiaComponent(
  {
    componentType: "view",
    nodeType: "fmdbext:phone",
    name: "default",
  },
  (
    {
      "jcr:title": label,
      helpText,
      placeholder,
      defaultValue,
      countrySelector,
      defaultCountry,
      topCountries,
      allowedCountries,
      checkFormat,
      pattern,
      minLength,
      maxLength,
      autocomplete,
      required,
      ...validationMsgs
    }: PhoneProps,
    { currentNode, currentResource },
  ) => {
    const { t } = useTranslation("formidable-extended-inputs", { keyPrefix: "fmdbext_phone" });
    const inputName = currentNode.getName();
    const nodeId = currentNode.getIdentifier();
    const inputId = `phone-${nodeId}`;
    const helpId = helpText ? helpTextId(nodeId) : undefined;

    const locale = currentResource.getLocale();
    const inputAttributes = {
      id: inputId,
      className: "fmdb-form-control fmdbext-phone-input",
      "aria-describedby": helpId,
      // aria-label fallback: without a title the input has no visible label
      "aria-label": label ? undefined : inputName,
      placeholder,
      required,
      autoComplete: autocomplete,
      ...validationDataAttributes(validationMsgs),
    };

    return (
      <div className="fmdb-form-group fmdbext-phone">
        {countrySelector === true && (
          <>
            <AddResources type="css" resources={buildModuleFileUrl(itiStyles)} />
            <AddResources type="css" resources={buildModuleFileUrl("dist/assets/style.css")} />
          </>
        )}
        {label && (
          <label htmlFor={inputId} className="fmdb-form-label">
            {label}
            {required && (
              <span className="fmdb-required-indicator" aria-hidden="true">
                *
              </span>
            )}
          </label>
        )}
        <HelpText id={helpId} text={helpText} />
        {countrySelector === true ? (
          <Island
            component={PhoneInput}
            props={{
              name: inputName,
              defaultValue,
              locale: [locale.getLanguage(), locale.getScript(), locale.getCountry()]
                .filter(Boolean)
                .join("-"),
              defaultCountry,
              topCountries,
              allowedCountries,
              checkFormat: checkFormat !== false,
              pattern: pattern || undefined,
              minLength,
              maxLength,
              invalidMessage: t("invalidNumber"),
              noCountryMessage: t("noCountry"),
              inputAttributes,
            }}
          />
        ) : (
          <input
            type="tel"
            name={inputName}
            {...inputAttributes}
            defaultValue={defaultValue}
            // Without a pattern the attribute is left out: an empty one would only accept an empty value
            pattern={checkFormat === false ? undefined : pattern || undefined}
            minLength={minLength}
            maxLength={maxLength}
          />
        )}
      </div>
    );
  },
);
