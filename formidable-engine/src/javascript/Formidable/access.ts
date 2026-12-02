import {gql, useQuery} from '@apollo/client';
import {sitePath} from './paths';

/** The permissions of the two entries, which formidable-engine declares (src/main/import/permissions.xml). */
export const FORMS_PERMISSION = 'formidableFormsAccess';
export const RESULTS_PERMISSION = 'formidableResultsAccess';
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
    /** formidable-engine runs on the site: the accordion shows nowhere else. */
    installed: boolean;
    forms: boolean;
    results: boolean;
}

/** What the current user may open in the Formidable accordion of a site. */
export const useFormidableAccess = (site: string): FormidableAccess => {
    const {loading, data} = useQuery<AccessData>(GET_FORMIDABLE_ACCESS, {
        variables: {path: sitePath(site)},
        skip: !site,
        fetchPolicy: 'cache-first'
    });
    const node = data?.jcr?.nodeByPath;
    const installed = Boolean(node?.site?.installedModulesWithAllDependencies?.includes(MODULE));
    return {
        loading: loading || (!data && Boolean(site)),
        installed,
        forms: installed && Boolean(node?.forms),
        results: installed && Boolean(node?.results)
    };
};
