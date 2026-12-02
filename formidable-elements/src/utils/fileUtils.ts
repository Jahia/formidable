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

/**
 * A size limit in the visitor's units: MB from one MB, KB from one KB, bytes under it, in the locale's number format
 * (fr: "2,5 Mo"). Rounded down to two decimals from one byte more, because the engine floors a limit typed in MB.
 */
export const formatByteLimit = (bytes: number, locale: string): string => {
	const [unitBytes, unit] = unitOf(bytes);
	const value = unitBytes === 1 ? bytes : Math.floor(((bytes + 1) / unitBytes) * 100) / 100;
	try {
		// Jahia writes fr_CA, Intl reads fr-CA
		return formatUnit(value, unit, locale.replaceAll('_', '-'));
	} catch (error) {
		if (!(error instanceof RangeError)) throw error;
		console.warn(`formidable: the language tag "${locale}" is unknown to Intl, sizes use the browser's format`);
		return formatUnit(value, unit, undefined);
	}
};

