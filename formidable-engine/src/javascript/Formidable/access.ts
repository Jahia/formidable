import {gql, useQuery} from '@apollo/client';
import type {ApolloError} from '@apollo/client';
import {sitePath} from './paths';

/** The permissions of the two entries, which formidable-engine declares (src/main/import/permissions.xml). */
const FORMS_PERMISSION = 'formidableFormsAccess';
const RESULTS_PERMISSION = 'formidableResultsAccess';
export const MODULE = 'formidable-engine';

const GET_FORMIDABLE_ACCESS = gql`
    query FormidableAccess($path: String!) {
        jcr {
            nodeByPath(path: $path) {
                uuid
                workspace
                forms: hasPermission(permissionName: "${FORMS_PERMISSION}")
                results: hasPermission(permissionName: "${RESULTS_PERMISSION}")
                site {
                    uuid
                    workspace
                    installedModulesWithAllDependencies
                }
            }
        }
    }
`;

interface AccessData {
    jcr?: {
        nodeByPath?: {
            forms?: boolean;
            results?: boolean;
            site?: {installedModulesWithAllDependencies?: string[]};
        };
    };
}

export interface FormidableAccess {
    loading: boolean;
    /** The access query failed: neither entry is known to be open. */
    error?: ApolloError;
    forms: boolean;
    results: boolean;
}

/** What the current user may open in the Formidable accordion of a site. */
export const useFormidableAccess = (site: string): FormidableAccess => {
    const {loading, error, data} = useQuery<AccessData>(GET_FORMIDABLE_ACCESS, {
        variables: {path: sitePath(site)},
        skip: !site,
        fetchPolicy: 'cache-first'
    });
    const node = data?.jcr?.nodeByPath;
    // formidable-engine runs on the site: the accordion shows nowhere else.
    const installed = Boolean(node?.site?.installedModulesWithAllDependencies?.includes(MODULE));
    return {
        loading: loading || (!data && !error),
        error,
        forms: installed && Boolean(node?.forms),
        results: installed && Boolean(node?.results)
    };
};
