import type {FileTypes} from '~/utils/fileTypes.server';
import {formatByteLimit} from '~/utils/fileUtils';
import {accepts, getDisplayFormats, isRestricted} from './fileAccept';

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
	/** The limits the files were checked against, which the message names. */
	limits: FieldLimits;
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
 * refused for the first limit it breaks: a file too large takes no place in the count. The count holds the files kept.
 */
export const selectFiles = (previous: File[], incoming: File[], limits: FieldLimits): Selection => {
	const seen = new Set(previous.map(fileKey));
	const selection: Selection = {limits, kept: [...previous], refusedType: [], refusedSize: [], refusedCount: []};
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

/** The number of files a selection refused, for every limit. */
export const refusedTotal = (selection: Selection): number =>
	selection.refusedType.length + selection.refusedSize.length + selection.refusedCount.length;

/** The last extension of a name, lower-cased, or the name itself when it has none. */
export const extensionFromName = (fileName: string): string => {
	const dotIndex = fileName.lastIndexOf('.');
	return dotIndex >= 0 ? fileName.slice(dotIndex).toLowerCase() : fileName;
};

/** The i18next function of the file field, keys under fmdb_inputFile. Messages are text: nothing is escaped for HTML. */
export type Translate = (key: string, options?: Record<string, unknown>) => string;

/** The formats a field accepts, as the type messages show them: `".pdf", ".png"`. Empty when it restricts nothing or accepts none. */
export const allowedFormatsLabel = (fileTypes: FileTypes): string =>
	getDisplayFormats(fileTypes).map(format => `"${format}"`).join(', ');

/** The formats a restricting field accepts, empty when it accepts none; nothing when the field restricts nothing. */
export const allowedFormatsAttribute = (fileTypes: FileTypes): string | undefined =>
	isRestricted(fileTypes) ? allowedFormatsLabel(fileTypes) : undefined;

/** What a selection tells the visitor: a lead line, then one line per problem. */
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
 * The message of a selection: one line for the refused types, one line per file too large, one line for the count.
 * The type line reads "was ignored" when the selection kept files, and "is not allowed" when it kept none.
 */
export const selectionMessage = (selection: Selection, t: Translate, locale: string): SelectionMessage | null => {
	const refused = refusedTotal(selection);
	if (refused === 0) return null;
	const {limits} = selection;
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
	if (selection.refusedSize.length > 0) {
		// refusedSize holds a file only under a size limit, so the limit is a number here
		const limit = formatByteLimit(limits.maxFileSizeBytes ?? 0, locale);
		for (const file of selection.refusedSize) {
			lines.push(t('fileTooLarge', {name: file.name, limit, interpolation: {escapeValue: false}}));
		}
	}
	if (selection.refusedCount.length > 0) {
		lines.push(t('tooManyFiles', {count: limits.maxFiles}));
	}
	// two files of one name over one limit say the same thing once
	return {lead: t('notAdded', {count: refused}), lines: Array.from(new Set(lines))};
};
