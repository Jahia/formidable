import {beforeAll, describe, expect, it} from 'vitest';
import i18next, {type i18n} from 'i18next';
import en from '../../../../settings/locales/en.json';
import fr from '../../../../settings/locales/fr.json';
import type {FileTypes} from '~/utils/fileTypes.server';
import {formatByteLimit} from '~/utils/fileUtils';
import {allowedFormatsAttribute, type FieldLimits, selectFiles, selectionMessage, type Translate} from './fileSelection';

const NBSP = String.fromCodePoint(0xa0);
// how Intl joins a number and its unit in some locales, by the ICU version
const NARROW_NBSP = String.fromCodePoint(0x202f);
const MB = 1_048_576;

/** A file as the browser hands it: only what the checks read. */
const file = (name: string, size = 100, type = '', lastModified = 1): File => ({name, size, type, lastModified} as File);

const pdfOnly: FileTypes = {tokens: ['application/pdf'], shown: {'application/pdf': ['.pdf']}, recognised: {'application/pdf': ['.pdf']}};
const anyType: FileTypes = {shown: {}, recognised: {}};

let instance: i18n;
const translate = (locale: string): Translate =>
	(key, options) => instance.getFixedT(locale, 'formidable-elements', 'fmdb_inputFile')(key, options);

beforeAll(async () => {
	instance = i18next.createInstance();
	await instance.init({
		resources: {en: {'formidable-elements': en}, fr: {'formidable-elements': fr}},
		lng: 'en',
		fallbackLng: false,
	});
});

describe('selectFiles', () => {
	const limits: FieldLimits = {fileTypes: pdfOnly, maxFileSizeBytes: 2 * MB, maxFiles: 3};

	it('keeps the valid files and refuses each other one for the first limit it breaks: type, then size, then count', () => {
		const selection = selectFiles([], [
			file('a.pdf'), file('run.exe'), file('big.pdf', 2 * MB + 1), file('b.pdf'), file('c.pdf'), file('d.pdf'),
		], limits);

		expect(selection.kept.map(f => f.name)).toEqual(['a.pdf', 'b.pdf', 'c.pdf']);
		expect(selection.refusedType.map(f => f.name)).toEqual(['run.exe']);
		// a file too large takes no place in the count
		expect(selection.refusedSize.map(f => f.name)).toEqual(['big.pdf']);
		expect(selection.refusedCount.map(f => f.name)).toEqual(['d.pdf']);
	});

	it('takes a file at the limit and refuses one byte over it', () => {
		const selection = selectFiles([], [file('at.pdf', 2 * MB, '', 1), file('over.pdf', 2 * MB + 1, '', 2)], limits);

		expect(selection.kept.map(f => f.name)).toEqual(['at.pdf']);
		expect(selection.refusedSize.map(f => f.name)).toEqual(['over.pdf']);
	});

	it('counts the files the field already keeps, and keeps a file selected twice once', () => {
		const kept = [file('a.pdf', 1, '', 1), file('b.pdf', 1, '', 2)];
		const selection = selectFiles(kept, [file('a.pdf', 1, '', 1), file('c.pdf', 1, '', 3), file('d.pdf', 1, '', 4)], limits);

		expect(selection.kept.map(f => f.name)).toEqual(['a.pdf', 'b.pdf', 'c.pdf']);
		expect(selection.refusedCount.map(f => f.name)).toEqual(['d.pdf']);
	});

	it.each([
		['no limit from the engine', undefined, undefined],
		['a limit that is not a positive number', 0, Number.NaN],
	])('checks no size and no count with %s: the server checks them', (_case, maxFileSizeBytes, maxFiles) => {
		const many = Array.from({length: 20}, (_, i) => file(`f${i}.bin`, 50 * MB, '', i));

		expect(selectFiles([], many, {fileTypes: anyType, maxFileSizeBytes, maxFiles}).kept).toHaveLength(20);
	});

	it('refuses the double extensions as the server does: the last extension decides', () => {
		const selection = selectFiles([], [
			file('test.pdf.exe', 10, 'application/x-msdownload', 1), file('test.docx.exe', 10, '', 2), file('test.exe.pdf', 10, '', 3),
		], {fileTypes: pdfOnly});

		expect(selection.refusedType.map(f => f.name)).toEqual(['test.pdf.exe', 'test.docx.exe']);
		expect(selection.kept.map(f => f.name)).toEqual(['test.exe.pdf']);
	});
});

describe('allowedFormatsAttribute', () => {
	it.each([
		['a field that restricts its types', pdfOnly, '".pdf"'],
		['a restricting field with no type left', {...pdfOnly, tokens: []}, ''],
		['a field that restricts nothing', anyType, undefined],
		['a field whose types hold any file', {...pdfOnly, tokens: ['*/*']}, undefined],
	])('tells %s apart', (_case, fileTypes: FileTypes, attribute) => {
		expect(allowedFormatsAttribute(fileTypes)).toBe(attribute);
	});
});

describe('formatByteLimit', () => {
	it.each([
		['en', 10 * MB, '10 MB'],
		['en', 2.5 * MB, '2.5 MB'],
		['fr', 2.5 * MB, `2,5${NBSP}Mo`],
		['de', 2.5 * MB, '2,5 MB'],
		['es', 2.5 * MB, '2,5 MB'],
		['en', 512 * 1024, '512 kB'],
		['fr', 512 * 1024, `512${NBSP}ko`],
		['en', 500, '500 bytes'],
		['fr', 500, `500${NBSP}octets`],
		['en', 1, '1 byte'],
	])('%s: %i bytes read %s', (locale, bytes, shown) => {
		expect(formatByteLimit(bytes, locale).replaceAll(NARROW_NBSP, NBSP)).toBe(shown);
	});

	it('rounds down, so the limit shown is never above the real one', () => {
		expect(formatByteLimit(Math.floor(1.239 * MB), 'en')).toBe('1.23 MB');
		expect(formatByteLimit(2 * MB - 1, 'en')).toBe('1.99 MB');
		expect(formatByteLimit(MB - 1, 'en')).toBe('1,023.99 kB');
	});

	it.each([
		[1.2, '1.2 MB'],
		[1.1, '1.1 MB'],
		[2.3, '2.3 MB'],
		[0.1, '102.4 kB'],
	])('shows %s MB, which the engine floors to bytes, as the editor typed it: %s', (megabytes, shown) => {
		expect(formatByteLimit(Math.floor(megabytes * MB), 'en')).toBe(shown);
	});

	it('reads a Jahia language tag, and falls back to the browser\'s format on a tag Intl refuses', () => {
		expect(formatByteLimit(2.5 * MB, 'fr_CA')).toMatch(/^2,5\sMo$/);
		const browserFormat = new Intl.NumberFormat(undefined, {style: 'unit', unit: 'megabyte', unitDisplay: 'short', maximumFractionDigits: 2});
		expect(formatByteLimit(2.5 * MB, 'x-invalid_')).toBe(browserFormat.format(2.5));
	});
});

describe('selectionMessage', () => {
	const limits: FieldLimits = {fileTypes: pdfOnly, maxFileSizeBytes: 2.5 * MB, maxFiles: 2};

	it('says nothing when every file is kept', () => {
		expect(selectionMessage(selectFiles([], [file('a.pdf')], limits), translate('en'), 'en')).toBeNull();
	});

	it('gives one line per problem, with the file name and the limit in the visitor\'s units', () => {
		const selection = selectFiles([], [
			file('a.pdf', 1, '', 1), file('run.exe', 1, '', 2), file('big.pdf', 3 * MB, '', 3), file('b.pdf', 1, '', 4), file('c.pdf', 1, '', 5),
		], limits);

		expect(selectionMessage(selection, translate('en'), 'en')).toEqual({
			lead: '3 files were not added:',
			lines: [
				'File ".exe" was ignored. Allowed formats: ".pdf".',
				'The file "big.pdf" is too large. The maximum size is 2.5 MB.',
				'You can add 2 files at most to this field.',
			],
		});
	});

	it('speaks French, with its quotes, its no-break spaces and its decimal comma', () => {
		const selection = selectFiles([], [file('a.pdf', 1, '', 1), file('gros.pdf', 3 * MB, '', 2)], limits);
		const message = selectionMessage(selection, translate('fr'), 'fr');

		expect(message?.lead).toBe(`1 fichier n’a pas été ajouté${NBSP}:`);
		// Intl joins the number and its unit with a no-break space, narrow or not by the ICU version
		expect(message?.lines.map(line => line.replaceAll(NARROW_NBSP, NBSP)))
			.toEqual([`Le fichier «${NBSP}gros.pdf${NBSP}» est trop volumineux. La taille maximale est de 2,5${NBSP}Mo.`]);
	});

	it('says "is not allowed" when no file is left, as the type check always did', () => {
		const selection = selectFiles([], [file('run.exe')], limits);

		expect(selectionMessage(selection, translate('en'), 'en')?.lines).toEqual(['File ".exe" is not allowed. Allowed formats: ".pdf".']);
	});

	it('writes one file in the singular', () => {
		const one: FieldLimits = {fileTypes: pdfOnly, maxFiles: 1};
		const selection = selectFiles([file('a.pdf', 1, '', 1)], [file('b.pdf', 1, '', 2)], one);

		expect(selectionMessage(selection, translate('en'), 'en')?.lines).toEqual(['You can add 1 file at most to this field.']);
		expect(selectionMessage(selection, translate('fr'), 'fr')?.lines).toEqual(['Vous pouvez ajouter 1 fichier au maximum à ce champ.']);
	});

	it('keeps a file name as it is: the message is text, never escaped nor rendered as HTML', () => {
		const name = '<img src=x onerror=alert(1)>.pdf';
		const selection = selectFiles([], [file(name, 3 * MB)], limits);

		expect(selectionMessage(selection, translate('en'), 'en')?.lines).toEqual([`The file "${name}" is too large. The maximum size is 2.5 MB.`]);
	});

	it('says one thing once: two files of one name over one limit', () => {
		const selection = selectFiles([], [file('big.pdf', 3 * MB, '', 1), file('big.pdf', 4 * MB, '', 2)], limits);

		expect(selectionMessage(selection, translate('en'), 'en')).toEqual({
			lead: '2 files were not added:',
			lines: ['The file "big.pdf" is too large. The maximum size is 2.5 MB.'],
		});
	});

	it('gives the contributor\'s messages, their placeholders filled, in place of the translated ones', () => {
		const selection = selectFiles([], [
			file('a.pdf', 1, '', 1), file('big.pdf', 3 * MB, '', 2), file('b.pdf', 1, '', 3), file('c.pdf', 1, '', 4),
		], limits);
		const messages = {fileTooLarge: '{{name}} weighs more than {{limit}}, {{other}} stays.', tooManyFiles: 'At most {{count}}.'};

		expect(selectionMessage(selection, translate('en'), 'en', messages)?.lines).toEqual([
			'big.pdf weighs more than 2.5 MB, {{other}} stays.',
			'At most 2.',
		]);
	});

	it('names each file too large when the contributor\'s message does not', () => {
		const selection = selectFiles([], [file('one.pdf', 3 * MB, '', 1), file('two.pdf', 4 * MB, '', 2)], limits);

		expect(selectionMessage(selection, translate('en'), 'en', {fileTooLarge: 'Too big.'})?.lines).toEqual([
			'"one.pdf": Too big.',
			'"two.pdf": Too big.',
		]);
	});

	it('keeps the translated message when the contributor\'s message is missing', () => {
		const selection = selectFiles([], [file('big.pdf', 3 * MB, '', 1)], limits);

		expect(selectionMessage(selection, translate('en'), 'en', {})?.lines).toEqual([
			'The file "big.pdf" is too large. The maximum size is 2.5 MB.',
		]);
	});
});

describe('the upload messages of each locale', () => {
	const keys = ['fileTooLarge', 'fileTypeRefused', 'fileTypeRefusedNoFormats', 'tooManyFiles_one', 'tooManyFiles_other', 'notAdded_one', 'notAdded_other', 'fileRemoved'] as const;

	it.each(keys)('%s is in English and in French', key => {
		expect(en.fmdb_inputFile[key]).toBeTruthy();
		expect(fr.fmdb_inputFile[key]).toBeTruthy();
	});

	it.each([
		['uploadTooManyFiles_one'], ['uploadTooManyFiles_other'], ['uploadRequestTooLarge'], ['uploadTooManyParts'],
	] as const)('the form error %s is in English and in French', key => {
		expect(en.fmdb_form[key]).toBeTruthy();
		expect(fr.fmdb_form[key]).toBeTruthy();
	});

	it.each([['fileTooLarge'], ['fileTypeRefused'], ['fileTypeRefusedNoFormats'], ['notAdded_one'], ['notAdded_other'], ['fileRemoved']] as const)(
		'the French %s puts no plain space before a colon nor inside its quotes',
		key => {
			expect(fr.fmdb_inputFile[key]).not.toMatch(/ :|« | »/);
		}
	);
});
