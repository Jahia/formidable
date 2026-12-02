import {formatByteLimit} from '~/components/Input/File/fileSelection';
import {fieldControlsOf, type FormControl} from './fieldActionMessages';
import {showFieldError} from './validationUtils';

/**
 * The `upload` object of an upload refusal (docs/administration/error-codes.md): the field, the file name as the
 * visitor sent it, and the limit broken. The name comes back from the request: it is text, never HTML.
 */
export interface UploadRefusal {
	field?: string;
	fileName?: string;
	maxBytes?: number;
	maxFiles?: number;
	maxParts?: number;
}

/** The sentences of the upload refusals, translated by the island. Each returns text. */
export interface UploadRefusalLabels {
	/** FMDB-019: one file over its limit. */
	fileTooLarge: (name: string, limit: string) => string;
	/** FMDB-020: more files than the field takes. */
	fieldTooManyFiles: (max: number) => string;
	/**
	 * FMDB-010 on a file: its type is refused, by its content or by its last extension, so the message names the file,
	 * with the formats the field shows (empty when the field accepts none).
	 */
	fileType: (name: string, allowedFormats: string) => string;
	/** FMDB-021: more files than the request takes. */
	requestTooManyFiles: (max: number) => string;
	/** FMDB-003: the request over its size limit. */
	requestTooLarge: string;
	/** FMDB-022, and a text value over the size limit (FMDB-019 with no file name). */
	tooMuchData: string;
}

const FILE_TOO_LARGE = 'FMDB-019';
const FIELD_TOO_MANY_FILES = 'FMDB-020';
const REQUEST_TOO_MANY_FILES = 'FMDB-021';
const TOO_MANY_PARTS = 'FMDB-022';
const REQUEST_TOO_LARGE = 'FMDB-003';
const FILE_TYPE = 'FMDB-010';

const stringOrNothing = (value: unknown): string | undefined => (typeof value === 'string' && value !== '' ? value : undefined);
const countOrNothing = (value: unknown): number | undefined =>
	(typeof value === 'number' && Number.isFinite(value) && value >= 0 ? value : undefined);

/** The `upload` object of a parsed answer, its keys checked one by one; nothing for any other shape. */
export const parseUploadRefusal = (body: unknown): UploadRefusal | undefined => {
	const upload = (body as {upload?: unknown} | null)?.upload;
	if (typeof upload !== 'object' || upload === null) return undefined;
	const {field, fileName, maxBytes, maxFiles, maxParts} = upload as Record<string, unknown>;
	return {
		field: stringOrNothing(field),
		fileName: stringOrNothing(fileName),
		maxBytes: countOrNothing(maxBytes),
		maxFiles: countOrNothing(maxFiles),
		maxParts: countOrNothing(maxParts),
	};
};

/** What the visitor is told of an upload refusal: under the control of its field, or above the form when it has none. */
export interface UploadRefusalMessage {
	text: string;
	control?: FormControl;
}

/** The file field the refusal names, when the form shows it. */
const fileControlOf = (form: HTMLFormElement, field: string | undefined): FormControl | undefined => {
	if (!field) return undefined;
	const {anchor, named} = fieldControlsOf(form, field);
	const control = anchor ?? named[0];
	return control instanceof HTMLInputElement && control.type === 'file' ? control : undefined;
};

/**
 * The message of an upload refusal, or null for a code that is not one, or for an answer without what its message
 * needs: the caller then shows the form's error message with the code, as for any other refusal.
 */
export const uploadRefusalMessage = (
	form: HTMLFormElement,
	errorCode: string | undefined,
	upload: UploadRefusal | undefined,
	labels: UploadRefusalLabels,
	locale: string,
): UploadRefusalMessage | null => {
	switch (errorCode) {
		case REQUEST_TOO_LARGE:
			return {text: labels.requestTooLarge};
		case TOO_MANY_PARTS:
			return {text: labels.tooMuchData};
		case REQUEST_TOO_MANY_FILES:
			return upload?.maxFiles === undefined ? null : {text: labels.requestTooManyFiles(upload.maxFiles)};
		case FILE_TOO_LARGE: {
			if (upload?.maxBytes === undefined) return null;
			// no file name: a text value over the limit, which no file message fits
			if (!upload.fileName) return {text: labels.tooMuchData};
			const text = labels.fileTooLarge(upload.fileName, formatByteLimit(upload.maxBytes, locale));
			return {text, control: fileControlOf(form, upload.field)};
		}
		case FIELD_TOO_MANY_FILES:
			return upload?.maxFiles === undefined
				? null
				: {text: labels.fieldTooManyFiles(upload.maxFiles), control: fileControlOf(form, upload.field)};
		case FILE_TYPE: {
			// a text field's validation refusal carries no upload object; a file the form does not show gets the code
			const control = fileControlOf(form, upload?.field);
			if (!control || !upload?.fileName) return null;
			const allowedFormats = control.dataset.fmdbAllowedFormats ?? '';
			return {text: labels.fileType(upload.fileName, allowedFormats), control};
		}
		default:
			return null;
	}
};

/**
 * Shows an upload refusal under its file field, as text: the field blocks the submission until the visitor changes its
 * files, and the focus, which the caller moves there, reads the message through aria-describedby.
 */
export const showUploadRefusal = (control: FormControl, text: string): void => {
	control.setCustomValidity(text);
	showFieldError(control, text, {live: false});
};

const HTML_ESCAPES: Record<string, string> = {'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'};

/** Text made safe for the form's message box, which renders HTML. */
export const escapeHtml = (text: string): string => text.replaceAll(/[&<>"']/g, character => HTML_ESCAPES[character]);
