import type {FileTypes} from '~/utils/fileTypes.server';
import {accepts, getDisplayFormats} from './fileAccept';

/**
 * What a file field checks as the visitor selects files, in the browser: the types, the size of each file and the
 * number of files, against the effective limits the engine hands the island. The server checks every one again.
 */
export interface FieldLimits {
	fileTypes: FileTypes;
	/** The size limit of one file, in bytes. Not a positive number: no size check in the browser. */
	maxFileSizeBytes?: number;
	/** The number of files of the field. Not a positive number: no count check in the browser. */
	maxFiles?: number;
}

/** The files of one selection: the ones the field keeps, and the ones it refuses, by the first limit they break. */
export interface Selection {
	kept: File[];
	refusedType: File[];
	refusedSize: File[];
	refusedCount: File[];
}

/** One file, as the field tells two files apart: a file selected twice is kept once. */
export const fileKey = (file: Pick<File, 'name' | 'size' | 'lastModified'>): string =>
	`${file.name}-${file.size}-${file.lastModified}`;

const isLimit = (limit: number | undefined): limit is number =>
	typeof limit === 'number' && Number.isFinite(limit) && limit > 0;

/**
 * Adds the new files to the ones the field keeps. Each new file is checked in order, type then size then count, and
 * refused for the first limit it breaks, so that a count message never names a file that is also too large. The
 * count holds the files already kept.
 */
export const selectFiles = (previous: File[], incoming: File[], limits: FieldLimits): Selection => {
	const seen = new Set(previous.map(fileKey));
	const selection: Selection = {kept: [...previous], refusedType: [], refusedSize: [], refusedCount: []};
	for (const file of incoming) {
		const key = fileKey(file);
		if (seen.has(key)) continue;
		seen.add(key);
		if (!accepts(file, limits.fileTypes)) {
			selection.refusedType.push(file);
		} else if (isLimit(limits.maxFileSizeBytes) && file.size > limits.maxFileSizeBytes) {
			selection.refusedSize.push(file);
		} else if (isLimit(limits.maxFiles) && selection.kept.length >= limits.maxFiles) {
			selection.refusedCount.push(file);
		} else {
			selection.kept.push(file);
		}
	}
	return selection;
};

/** The number of files a selection refused. */
export const refusedCount = (selection: Selection): number =>
	selection.refusedType.length + selection.refusedSize.length + selection.refusedCount.length;

/** One MB, as the server counts it: uploadMaxFileSizeBytes=10485760 is 10 MB. */
const BYTES_PER_MB = 1_048_576;
const BYTES_PER_KB = 1024;

/** A size in the largest unit it reaches, MB, KB or bytes, as Intl names the unit. */
const unitOf = (bytes: number): [number, string] => {
	if (bytes >= BYTES_PER_MB) return [bytes / BYTES_PER_MB, 'megabyte'];
	if (bytes >= BYTES_PER_KB) return [bytes / BYTES_PER_KB, 'kilobyte'];
	return [bytes, 'byte'];
};

/**
 * A size limit in the visitor's units: MB from one MB, KB under it, in the locale's number format (fr: "2,5 Mo").
 * Rounded down to two decimals, so the limit shown is never above the real one.
 */
export const formatByteLimit = (bytes: number, locale: string): string => {
	const [value, unit] = unitOf(bytes);
	const floored = Math.floor(value * 100) / 100;
	try {
		return new Intl.NumberFormat(locale, {style: 'unit', unit, unitDisplay: 'short', maximumFractionDigits: 2}).format(floored);
	} catch {
		// an unknown locale tag: the visitor's browser default
		return new Intl.NumberFormat(undefined, {style: 'unit', unit, unitDisplay: 'short', maximumFractionDigits: 2}).format(floored);
	}
};

/** The last extension of a name, lower-cased, or the name itself when it has none. */
export const extensionFromName = (fileName: string): string => {
	const dotIndex = fileName.lastIndexOf('.');
	return dotIndex >= 0 ? fileName.slice(dotIndex).toLowerCase() : fileName;
};

/** The i18next function of the file field, keys under fmdb_inputFile. Messages are text: nothing is escaped for HTML. */
export type Translate = (key: string, options?: Record<string, unknown>) => string;

/** The formats a field accepts, as the type messages show them: `".pdf", ".png"`. Empty when the field restricts nothing. */
export const allowedFormatsLabel = (fileTypes: FileTypes): string =>
	getDisplayFormats(fileTypes).map(format => `"${format}"`).join(', ');

/** What a selection tells the visitor: a lead line, then one line per problem. Null when nothing was refused. */
export interface SelectionMessage {
	lead: string;
	lines: string[];
}

/** The key of the type message: one file or several, ignored next to kept files or refused with none kept. */
const typeMessageKey = (several: boolean, ignored: boolean): string => {
	if (ignored) return several ? 'ignoredMultipleInvalidFiles' : 'ignoredSingleInvalidFile';
	return several ? 'multipleInvalidFiles' : 'singleInvalidFile';
};

/**
 * The message of a selection: one line for the refused types (the existing type message), one line per file too
 * large, one line for the count. `kept` says whether the field kept files: the type line reads "was ignored" then,
 * "is not allowed" otherwise, as the type check always said.
 */
export const selectionMessage = (selection: Selection, limits: FieldLimits, t: Translate, locale: string): SelectionMessage | null => {
	const refused = refusedCount(selection);
	if (refused === 0) return null;
	const lines: string[] = [];
	if (selection.refusedType.length > 0) {
		const allowedTypes = allowedFormatsLabel(limits.fileTypes);
		const invalidFormats = Array.from(new Set(selection.refusedType.map(file => extensionFromName(file.name))))
			.map(format => `"${format}"`)
			.join(', ');
		const key = typeMessageKey(selection.refusedType.length > 1, selection.kept.length > 0);
		// no type left: the field accepts no file, and there is no list of formats to give
		lines.push(allowedTypes === '' ? t('noAcceptedType') : t(key, {invalidFormats, allowedTypes, interpolation: {escapeValue: false}}));
	}
	for (const file of selection.refusedSize) {
		lines.push(t('fileTooLarge', {
			name: file.name,
			limit: formatByteLimit(limits.maxFileSizeBytes ?? 0, locale),
			interpolation: {escapeValue: false},
		}));
	}
	if (selection.refusedCount.length > 0) {
		lines.push(t('tooManyFiles', {count: limits.maxFiles}));
	}
	// two files of one name over one limit say the same thing once
	return {lead: t('notAdded', {count: refused}), lines: Array.from(new Set(lines))};
};
