import {beforeAll, describe, expect, it} from 'vitest';
import i18next, {type i18n} from 'i18next';
import en from '../../settings/locales/en.json';
import fr from '../../settings/locales/fr.json';
import {uploadRefusalLabels, type UploadRefusalLabels} from './uploadRefusals';

const NBSP = String.fromCodePoint(0xa0);

let instance: i18n;
const labelsOf = (locale: string): UploadRefusalLabels => uploadRefusalLabels(
	(key, options) => instance.getFixedT(locale, 'formidable-elements', 'fmdb_form')(key, options),
	(key, options) => instance.getFixedT(locale, 'formidable-elements', 'fmdb_inputFile')(key, options),
);

beforeAll(async () => {
	instance = i18next.createInstance();
	await instance.init({
		resources: {en: {'formidable-elements': en}, fr: {'formidable-elements': fr}},
		lng: 'en',
		fallbackLng: false,
	});
});

describe('uploadRefusalLabels', () => {
	it.each([
		['".pdf"', 'The type of the file "run.exe" is not allowed. Allowed formats: ".pdf".'],
		['', 'This field accepts no file.'],
		[undefined, 'The type of the file "run.exe" is not allowed.'],
	])('gives a type refusal for the formats %j', (allowedFormats, text) => {
		expect(labelsOf('en').fileType('run.exe', allowedFormats)).toBe(text);
	});

	it('gives the count codes one sentence, in the singular and the plural', () => {
		expect(labelsOf('en').tooManyFiles(1)).toBe('Too many files. You can send 1 file at most.');
		expect(labelsOf('en').tooManyFiles(3)).toBe('Too many files. You can send 3 files at most.');
		expect(labelsOf('fr').tooManyFiles(1)).toBe('Trop de fichiers. Vous pouvez envoyer 1 fichier au maximum.');
	});

	it('keeps a file name as text, and speaks French with its no-break spaces', () => {
		expect(labelsOf('en').fileTooLarge('<b>a</b>.pdf', '2 MB')).toBe('The file "<b>a</b>.pdf" is too large. The maximum size is 2 MB.');
		expect(labelsOf('fr').fileType('run.exe', undefined)).toBe(`Le type du fichier «${NBSP}run.exe${NBSP}» n’est pas autorisé.`);
	});

	it('suggests removing files or text when the form sent too much data', () => {
		expect(labelsOf('en').tooMuchData).toBe('The form sent too much data. Remove some files or shorten your answers, then send again.');
	});
});
