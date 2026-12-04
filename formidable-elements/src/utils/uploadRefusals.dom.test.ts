// @vitest-environment jsdom
import {beforeAll, describe, expect, it} from 'vitest';
import i18next, {type i18n} from 'i18next';
import '~/utils/testSupport/cssEscape';
import en from '../../settings/locales/en.json';
import {uploadRefusalLabels, uploadRefusalMessage, type UploadRefusalLabels} from './uploadRefusals';

const MB = 1_048_576;

let instance: i18n;
let labels: UploadRefusalLabels;

beforeAll(async () => {
	instance = i18next.createInstance();
	await instance.init({resources: {en: {'formidable-elements': en}}, lng: 'en', fallbackLng: false});
	labels = uploadRefusalLabels(
		(key, options) => instance.getFixedT('en', 'formidable-elements', 'fmdb_form')(key, options),
		(key, options) => instance.getFixedT('en', 'formidable-elements', 'fmdb_inputFile')(key, options),
	);
});

/** A form with one file field, and the data attributes its view writes. */
const formWith = (attributes: string): HTMLFormElement => {
	document.body.innerHTML = `<form><input type="file" name="doc" ${attributes}></form>`;
	return document.querySelector('form')!;
};

describe('uploadRefusalMessage with the messages of the field', () => {
	it('gives a refusal of the size the contributor\'s message of the field, under the field', () => {
		const form = formWith('data-fmdb-msg-file-too-large="{{name}} is over {{limit}}."');

		const message = uploadRefusalMessage(form, 'FMDB-019', {field: 'doc', fileName: 'big.pdf', maxBytes: 2 * MB}, labels, 'en');

		expect(message?.text).toBe('big.pdf is over 2 MB.');
		expect(message?.control).toBe(form.querySelector('input'));
	});

	it('gives a refusal of the count of the field the contributor\'s message of the field', () => {
		const form = formWith('data-fmdb-msg-too-many-files="{{count}} files at most."');

		expect(uploadRefusalMessage(form, 'FMDB-020', {field: 'doc', maxFiles: 3}, labels, 'en')?.text).toBe('3 files at most.');
	});

	it('keeps the form\'s sentence for the count of the whole request, which no field owns', () => {
		const form = formWith('data-fmdb-msg-too-many-files="{{count}} files at most."');

		expect(uploadRefusalMessage(form, 'FMDB-021', {maxFiles: 3}, labels, 'en')?.text)
			.toBe('Too many files. You can send 3 files at most.');
	});

	it('keeps the translated sentence when the field\'s message is blank', () => {
		const form = formWith('data-fmdb-msg-file-too-large="   "');

		expect(uploadRefusalMessage(form, 'FMDB-019', {field: 'doc', fileName: 'big.pdf', maxBytes: 2 * MB}, labels, 'en')?.text)
			.toBe('The file "big.pdf" is too large. The maximum size is 2 MB.');
	});
});
