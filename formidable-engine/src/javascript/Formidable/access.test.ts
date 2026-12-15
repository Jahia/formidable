import {describe, expect, it, vi} from 'vitest';
import {useQuery} from '@apollo/client';
import {useFormidableAccess} from './access';

vi.mock('@apollo/client', () => ({gql: () => ({}), useQuery: vi.fn()}));

const answer = (forms: boolean, results: boolean, modules = ['formidable-engine']) => ({
    jcr: {nodeByPath: {forms, results, site: {installedModulesWithAllDependencies: modules}}}
});

const accessWith = (result: object) => {
    vi.mocked(useQuery).mockReturnValue(result as ReturnType<typeof useQuery>);
    return useFormidableAccess('acme');
};

describe('useFormidableAccess', () => {
    it('keeps loading until an answer or an error is known', () => {
        expect(accessWith({loading: true}).loading).toBe(true);
        expect(accessWith({loading: false}).loading).toBe(true);
        expect(accessWith({loading: false, data: answer(true, true)}).loading).toBe(false);
        expect(accessWith({loading: false, error: new Error('refused')}).loading).toBe(false);
    });

    it('returns the error of a failed query, and opens no entry', () => {
        const error = new Error('refused');
        expect(accessWith({loading: false, error})).toEqual({loading: false, error, forms: false, results: false});
    });

    it('opens the entries that the permissions of the user allow', () => {
        expect(accessWith({loading: false, data: answer(true, true)})).toMatchObject({forms: true, results: true});
        expect(accessWith({loading: false, data: answer(false, true)})).toMatchObject({forms: false, results: true});
        expect(accessWith({loading: false, data: answer(false, false)})).toMatchObject({forms: false, results: false});
    });

    it('opens no entry on a site where formidable-engine does not run', () => {
        expect(accessWith({loading: false, data: answer(true, true, ['jcontent'])})).toMatchObject({forms: false, results: false});
    });
});
