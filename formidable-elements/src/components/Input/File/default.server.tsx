import {Island, jahiaComponent} from "@jahia/javascript-modules-library";
import FileInput from "./File.client";
import {type BaseValidationMessageProps, validationDataAttributes} from "@jahia/formidable-library";
import {HelpText, helpTextId} from "@jahia/formidable-library";
import {fileTypesOf} from "~/utils/fileTypes.server";
import {fileLimitsOf} from "~/utils/fileLimits.server";

interface InputFileProps extends BaseValidationMessageProps {
	"jcr:title"?: string;
	helpText?: string;
	multiple?: boolean;
	required?: boolean;
}

jahiaComponent(
	{
		componentType: "view",
		nodeType: "fmdb:inputFile",
		name: "default"
	},
	(
		{"jcr:title": label, helpText, multiple, required, ...validationMsgs}: InputFileProps,
		{currentNode}
	) => {
		// Generate unique id and name
		const inputId = `input-${currentNode.getIdentifier()}`;
		const inputName = currentNode.getName();

		const helpId = helpText ? helpTextId(currentNode.getIdentifier()) : undefined;

		return (
			<div className="fmdb-form-group">
				{/* both hooks: fmdb-form-label is what a stylesheet gives every field label, fmdb-file-label
				    what it adds for this one — a file label carrying only the second escaped the first */}
				{label && (
					<label htmlFor={inputId} className="fmdb-form-label fmdb-file-label">
						{label}
						{required && <span className="fmdb-required-indicator" aria-hidden="true">*</span>}
					</label>
				)}
				<HelpText id={helpId} text={helpText}/>
				<Island
					component={FileInput}
					props={{
						inputId,
						inputName,
						// what the server lets through: the field's types restricted to the allowed ones, or all of them
						fileTypes: fileTypesOf(currentNode),
						// the effective limits: the lower of the field's settings and the server's, from the engine
						...fileLimitsOf(currentNode),
						multiple,
						required,
						describedBy: helpId,
						validationAttributes: validationDataAttributes(validationMsgs)
					}}
				/>
			</div>
		);
	}
);
