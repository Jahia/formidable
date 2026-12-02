/**
 * The paths of the Formidable accordion of jContent. jContent keeps one JCR path per accordion in its state and
 * its URL; this accordion reads it as one of three sections:
 * - forms: the folder of the forms of the site, which the Forms entry lists;
 * - form: a form of that folder, or a node in it, which opens in the Page Builder;
 * - results: the results root of the site, which the Results entry shows.
 */
export const FORMIDABLE_MODE = 'formidable';

export type FormidableSection = 'forms' | 'form' | 'results';

export const sitePath = (site: string) => `/sites/${site}`;
export const formidablePath = (site: string) => `${sitePath(site)}/formidable`;
export const formsPath = (site: string) => `${formidablePath(site)}/forms`;
export const resultsPath = (site: string) => `${sitePath(site)}/formidable-results`;

export const sectionOf = (site: string, path: string | undefined): FormidableSection | null => {
    if (!path) {
        return null;
    }

    if (path === resultsPath(site)) {
        return 'results';
    }

    if (path === formsPath(site)) {
        return 'forms';
    }

    return path.startsWith(formsPath(site) + '/') ? 'form' : null;
};

/** The path a URL of the accordion names, from the elements after the mode: any other path lands on Forms. */
export const pathFromUrl = (site: string, pathElements: string[]) => {
    const path = `${sitePath(site)}/${pathElements.join('/')}`;
    return sectionOf(site, path) ? path : formsPath(site);
};

/** The part of the URL after the mode, for a path of the site. */
export const urlPathPart = (site: string, path: string) =>
    (path.startsWith(sitePath(site) + '/') ? path.substring(sitePath(site).length) : '');

/** The URL of the accordion on a path, as jContent's router reads it: each character but the slash encoded. */
export const formidableUrl = (site: string, language: string, path: string) =>
    `/jcontent/${site}/${language}/${FORMIDABLE_MODE}${urlPathPart(site, path).replace(/[^/]/g, encodeURIComponent)}`;
