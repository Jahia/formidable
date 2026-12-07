/**
 * Formats file size in bytes to human readable format
 * @param bytes - File size in bytes
 * @returns Formatted file size string (e.g., "1.5 MB")
 */
export const formatFileSize = (bytes: number): string => {
	if (bytes === 0) return '0 Bytes';
	const k = 1024;
	const sizes = ['Bytes', 'KB', 'MB', 'GB'];
	const i = Math.floor(Math.log(bytes) / Math.log(k));
	return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + ' ' + sizes[i];
};

/** One MB, as the server counts it: uploadMaxFileSizeBytes=10485760 is 10 MB. */
const BYTES_PER_MB = 1_048_576;
const BYTES_PER_KB = 1024;

/** The unit a size reaches, MB, KB or bytes, with its size in bytes, as Intl names the unit. */
const unitOf = (bytes: number): [number, string] => {
	if (bytes >= BYTES_PER_MB) return [BYTES_PER_MB, 'megabyte'];
	if (bytes >= BYTES_PER_KB) return [BYTES_PER_KB, 'kilobyte'];
	return [1, 'byte'];
};

const formatUnit = (value: number, unit: string, locale: string | undefined): string =>
	new Intl.NumberFormat(locale, {style: 'unit', unit, unitDisplay: unit === 'byte' ? 'long' : 'short', maximumFractionDigits: 2})
		.format(value);

/** One file, as the field tells two files apart: a file selected twice is kept once. */
export const fileKey = (file: Pick<File, 'name' | 'size' | 'lastModified'>): string =>
	`${file.name}-${file.size}-${file.lastModified}`;

/**
 * The largest value of two decimals whose bytes, floored as the engine floors a limit typed in MB, stay within the
 * limit: 1.2 MB reads as typed, and one byte under 2 MB reads 1.99 MB.
 */
const hundredthsWithin = (bytes: number, unitBytes: number): number => {
	const hundredths = Math.floor(((bytes + 1) * 100) / unitBytes);
	return Math.floor((hundredths * unitBytes) / 100) > bytes ? hundredths - 1 : hundredths;
};

/**
 * A size limit in the visitor's units: MB from one MB, KB from one KB, bytes under it, in the locale's number format
 * (fr: "2,5 Mo"). Never above the real limit.
 */
export const formatByteLimit = (bytes: number, locale: string): string => {
	const [unitBytes, unit] = unitOf(bytes);
	const value = unitBytes === 1 ? bytes : hundredthsWithin(bytes, unitBytes) / 100;
	try {
		// Jahia writes fr_CA, Intl reads fr-CA
		return formatUnit(value, unit, locale.replaceAll('_', '-'));
	} catch (error) {
		if (!(error instanceof RangeError)) throw error;
		console.warn(`formidable: the language tag "${locale}" is unknown to Intl, sizes use the browser's format`);
		return formatUnit(value, unit, undefined);
	}
};

export interface FileMessages {
	fileTooLarge?: string;
	tooManyFiles?: string;
}

// blank is none: the field never shows an empty error
const authored = (value: string | undefined): string | undefined => value?.trim() || undefined;

export const fileMessagesOf = (input: HTMLElement): FileMessages => ({
	fileTooLarge: authored(input.dataset.fmdbMsgFileTooLarge),
	tooManyFiles: authored(input.dataset.fmdbMsgTooManyFiles),
});

const PLACEHOLDER = /\{\{\s*(\w+)\s*\}\}/g;

/** An unknown placeholder stays as typed. The result is text, never HTML. */
export const fillPlaceholders = (template: string, values: Record<string, string | number>): string =>
	template.replaceAll(PLACEHOLDER, (match, key: string) => (Object.hasOwn(values, key) ? String(values[key]) : match));

// a text with no {{name}} gets the name in front, so that each refused file stays named
export const fileTooLargeLine = (template: string, name: string, limit: string): string => {
	const line = fillPlaceholders(template, {name, limit});
	return /\{\{\s*name\s*\}\}/.test(template) ? line : `"${name}": ${line}`;
};
