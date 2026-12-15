import React, {useEffect} from 'react';
import {Loader} from '@jahia/moonstone';
import {registry} from '@jahia/ui-extender';
import {FormResultsApp} from '../FormResults';
import {useFormidableAccess} from './access';
import {goTo, useJContentPath, useJContentSite} from './jcontent';
import {formsPath, resultsPath, sectionOf} from './paths';

/**
 * The page of the Formidable accordion for the path jContent holds: the Results page, or jContent's own content
 * route for the forms folder and each form, with the table of the accordion's tableConfig. A path the user may
 * not open sends to the first entry they may.
 */
export const FormidableRoute = (routeProps: Record<string, unknown>) => {
    const site = useJContentSite();
    const path = useJContentPath();
    const access = useFormidableAccess(site);
    const section = sectionOf(site, path);
    const isAllowed = section === 'results' ? access.results : section !== null && access.forms;
    const fallback = (access.forms && formsPath(site)) || (access.results && resultsPath(site)) || null;
    const redirect = !access.loading && !isAllowed && fallback && fallback !== path ? fallback : null;

    useEffect(() => {
        if (redirect) {
            goTo(redirect, {replace: true});
        }
    }, [redirect]);

    if (access.loading) {
        return <div style={{display: 'flex', flex: 1, justifyContent: 'center', alignItems: 'center'}}><Loader size="big"/></div>;
    }

    if (!isAllowed) {
        return null;
    }

    if (section === 'results') {
        return <FormResultsApp siteKey={site}/>;
    }

    const ContentRoute = registry.get('accordionItem', 'renderDefaultContentTrees')?.routeComponent as React.ComponentType | undefined;
    return ContentRoute ? <ContentRoute {...routeProps}/> : null;
};
