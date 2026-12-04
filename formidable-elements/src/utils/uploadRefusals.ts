import {fieldControlsOf, type FormControl} from './fieldActionMessages';
import {fileKey, fileMessagesOf, fileTooLargeLine, fillPlaceholders, formatByteLimit} from './fileUtils';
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
}

/** The sentences of the upload refusals, translated by the island. Each is text, never HTML. */
export interface UploadRefusalLabels {
	/** FMDB-019: one file over its limit. */
	fileTooLarge: (name: string, limit: string) => string;
	/** FMDB-020 and FMDB-021: more files than the field or the request takes. */
	tooManyFiles: (max: number) => string;
	/**
	 * FMDB-010 on a file: its type is refused, by its content or by its last extension. The message names the file, with
	 * the formats the field shows, or alone when it restricts nothing in the browser; empty formats, a field that accepts
	 * none, give the sentence of that field without the name.
	 */
	fileType: (name: string, allowedFormats: string | undefined) => string;
	/** FMDB-003: the request over its size limit. */
	requestTooLarge: string;
	/** FMDB-022, and a text value over the size limit (FMDB-019 with no file name). */
	tooMuchData: string;
}

/** An i18next function bound to one key prefix. */
type Translate = (key: string, options?: Record<string, unknown>) => string;

/**
 * The sentences of the upload refusals from the form's messages (`tForm`, fmdb_form) and the file field's (`tFile`,
 * fmdb_inputFile). Interpolation is not escaped: the file name comes back from the request, and the form escapes it.
 */
export const uploadRefusalLabels = (tForm: Translate, tFile: Translate): UploadRefusalLabels => ({
	fileTooLarge: (name, limit) => tFile('fileTooLarge', {name, limit, interpolation: {escapeValue: false}}),
	tooManyFiles: max => tForm('uploadTooManyFiles', {count: max}),
	fileType: (name, allowedFormats) => {
		if (allowedFormats === undefined) return tFile('fileTypeRefusedNoFormats', {name, interpolation: {escapeValue: false}});
		if (allowedFormats === '') return tFile('noAcceptedType');
		return tFile('fileTypeRefused', {name, allowedTypes: allowedFormats, interpolation: {escapeValue: false}});
	},
	requestTooLarge: tForm('uploadRequestTooLarge'),
	tooMuchData: tForm('uploadTooManyParts'),
});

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
	const {field, fileName, maxBytes, maxFiles} = upload as Record<string, unknown>;
	return {
		field: stringOrNothing(field),
		fileName: stringOrNothing(fileName),
		maxBytes: countOrNothing(maxBytes),
		maxFiles: countOrNothing(maxFiles),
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

/** FMDB-019: the field's own size message when its editor wrote one, else the default line. */
const fileTooLargeMessage = (
	form: HTMLFormElement,
	upload: UploadRefusal | undefined,
	labels: UploadRefusalLabels,
	locale: string,
): UploadRefusalMessage | null => {
	if (upload?.maxBytes === undefined) return null;
	// no file name: a text value over the limit, which no file message fits
	if (!upload.fileName) return {text: labels.tooMuchData};
	const control = fileControlOf(form, upload.field);
	const limit = formatByteLimit(upload.maxBytes, locale);
	const authored = control && fileMessagesOf(control).fileTooLarge;
	const text = authored ? fileTooLargeLine(authored, upload.fileName, limit) : labels.fileTooLarge(upload.fileName, limit);
	return {text, control};
};

/** FMDB-020: the field's own count message when its editor wrote one, else the default line. */
const fieldTooManyFilesMessage = (
	form: HTMLFormElement,
	upload: UploadRefusal | undefined,
	labels: UploadRefusalLabels,
): UploadRefusalMessage | null => {
	if (upload?.maxFiles === undefined) return null;
	const control = fileControlOf(form, upload.field);
	const authored = control && fileMessagesOf(control).tooManyFiles;
	const text = authored ? fillPlaceholders(authored, {count: upload.maxFiles}) : labels.tooManyFiles(upload.maxFiles);
	return {text, control};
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
			return upload?.maxFiles === undefined ? null : {text: labels.tooManyFiles(upload.maxFiles)};
		case FILE_TOO_LARGE:
			return fileTooLargeMessage(form, upload, labels, locale);
		case FIELD_TOO_MANY_FILES:
			return fieldTooManyFilesMessage(form, upload, labels);
		case FILE_TYPE: {
			// a text field's validation refusal carries no upload object; a file the form does not show goes above the form
			if (!upload?.fileName) return null;
			const control = fileControlOf(form, upload.field);
			return {text: labels.fileType(upload.fileName, control?.dataset.fmdbAllowedFormats), control};
		}
		default:
			return null;
	}
};

/**
 * Shows an upload refusal under its file field, as text: the field blocks the submission until the visitor changes its
 * files, and the focus, which the caller moves there, reads the message through aria-describedby. The field keeps the
 * key of the refused file, and lifts the refusal once that file is no longer selected.
 */
export const showUploadRefusal = (control: FormControl, text: string, fileName?: string): void => {
	control.setCustomValidity(text);
	const sent = fileName && control instanceof HTMLInputElement && control.files ? Array.from(control.files) : [];
	const keys = sent.filter(file => file.name === fileName).map(fileKey);
	if (keys.length > 0) {
		// a file name holds no slash
		control.dataset.fmdbRefusedFiles = keys.join('/');
	} else {
		delete control.dataset.fmdbRefusedFiles;
		if (fileName) {
			console.warn(`formidable: no selected file of "${control.name}" is named "${fileName}": the refusal lifts at the next change`);
		}
	}
	showFieldError(control, text, {live: false});
};

/** The keys of the files of a field that the server refused, as `fileKey` gives them. */
export const refusedFileKeys = (control: FormControl): string[] => control.dataset.fmdbRefusedFiles?.split('/') ?? [];

const HTML_ESCAPES: Record<string, string> = {'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'};

/** Text made safe for the form's message box, which renders HTML. */
export const escapeHtml = (text: string): string => text.replaceAll(/[&<>"']/g, character => HTML_ESCAPES[character]);
