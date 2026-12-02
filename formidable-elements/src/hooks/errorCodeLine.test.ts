import {describe, expect, it} from 'vitest';
import en from '../../settings/locales/en.json';
import fr from '../../settings/locales/fr.json';

const NO_BREAK_SPACE = String.fromCodePoint(0xa0);

describe('the error code line of each locale', () => {
	it.each([
		['en', en.fmdb_form.errorCode],
		['fr', fr.fmdb_form.errorCode]
	])('%s shows the code', (_locale, line) => {
		expect(line).toContain('{{code}}');
	});

	it('keeps the French colon on the line of its word', () => {
		expect(fr.fmdb_form.errorCode).toBe(`Code d'erreur${NO_BREAK_SPACE}: {{code}}`);
	});
});
