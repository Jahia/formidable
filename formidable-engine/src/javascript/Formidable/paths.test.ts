import {describe, expect, it} from 'vitest';
import {formsPath, pathFromUrl, resultsPath, sectionOf} from './paths';

describe('sectionOf', () => {
    it('tells the two sections of the accordion apart', () => {
        expect(sectionOf('acme', '/sites/acme/formidable/forms')).toEqual('forms');
        expect(sectionOf('acme', '/sites/acme/formidable/forms/contact')).toEqual('forms');
        expect(sectionOf('acme', '/sites/acme/formidable/forms/contact/fields/email')).toEqual('forms');
        expect(sectionOf('acme', '/sites/acme/formidable-results')).toEqual('results');
    });

    it('knows no other path', () => {
        expect(sectionOf('acme', '/sites/acme/formidable')).toBeNull();
        expect(sectionOf('acme', '/sites/acme/formidable/formsX')).toBeNull();
        expect(sectionOf('acme', '/sites/acme/contents/contact')).toBeNull();
        expect(sectionOf('acme', '/sites/other/formidable/forms')).toBeNull();
        expect(sectionOf('acme', undefined)).toBeNull();
    });
});

describe('pathFromUrl', () => {
    it('keeps a path of the accordion', () => {
        expect(pathFromUrl('acme', ['formidable', 'forms', 'contact'])).toEqual('/sites/acme/formidable/forms/contact');
        expect(pathFromUrl('acme', ['formidable-results'])).toEqual(resultsPath('acme'));
    });

    it('sends any other path to Forms', () => {
        expect(pathFromUrl('acme', [])).toEqual(formsPath('acme'));
        expect(pathFromUrl('acme', ['home'])).toEqual(formsPath('acme'));
    });
});
