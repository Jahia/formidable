import {describe, expect, it} from 'vitest';
import {formidableUrl, formsPath, pathFromUrl, resultsPath, sectionOf, urlPathPart} from './paths';

describe('sectionOf', () => {
    it('tells the three sections of the accordion apart', () => {
        expect(sectionOf('acme', '/sites/acme/formidable/forms')).toEqual('forms');
        expect(sectionOf('acme', '/sites/acme/formidable/forms/contact')).toEqual('form');
        expect(sectionOf('acme', '/sites/acme/formidable/forms/contact/fields/email')).toEqual('form');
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

describe('the URL of a path', () => {
    it('is the path after the site, after the mode', () => {
        expect(urlPathPart('acme', '/sites/acme/formidable/forms')).toEqual('/formidable/forms');
        expect(urlPathPart('acme', '/sites/other/formidable/forms')).toEqual('');
        expect(formidableUrl('acme', 'fr', '/sites/acme/formidable-results')).toEqual('/jcontent/acme/fr/formidable/formidable-results');
    });

    it('encodes every character of a name but the slash', () => {
        expect(formidableUrl('acme', 'en', '/sites/acme/formidable/forms/a b')).toEqual('/jcontent/acme/en/formidable/formidable/forms/a%20b');
    });
});
