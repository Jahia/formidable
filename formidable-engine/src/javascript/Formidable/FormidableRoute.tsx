import React, {useEffect} from 'react';
import {EmptyData, Form, Loader} from '@jahia/moonstone';
import {registry} from '@jahia/ui-extender';
import {useTranslation} from 'react-i18next';
import {FormResultsApp} from '../FormResults';
import {useFormidableAccess} from './access';
import {goTo, useJContentPath, useJContentSite} from './jcontent';
import {formsPath, resultsPath, sectionOf} from './paths';

type RouteProps = Record<string, unknown>;

/**
 * The page of the Formidable accordion for the path jContent holds: the Results page, or jContent's own content
 * route for the forms folder and each form, with the table of the accordion's tableConfig. A path the user may
 * not open sends to the first entry they may, and a user who may open neither reads which permissions are missing.
 * A failed access query, and a jContent that registers no content route, each show their own message.
 */
export const FormidableRoute = (routeProps: RouteProps) => {
    const {t} = useTranslation('formidable-engine');
    const site = useJContentSite();
    const path = useJContentPath();
    const access = useFormidableAccess(site);
    const section = sectionOf(site, path);
    const isAllowed = section === 'results' ? access.results : section === 'forms' && access.forms;
    const fallback = (access.forms && formsPath(site)) || (access.results && resultsPath(site)) || null;
    const redirect = !access.loading && !isAllowed && fallback && fallback !== path ? fallback : null;
    const contentTrees = registry.get('accordionItem', 'renderDefaultContentTrees') as {routeComponent?: React.ComponentType<RouteProps>} | undefined;
    const ContentRoute = contentTrees?.routeComponent;
    const isContentRouteMissing = section === 'forms' && isAllowed && !ContentRoute;

    useEffect(() => {
        if (redirect) {
            goTo(redirect, {replace: true});
        }
    }, [redirect]);

    useEffect(() => {
        if (isContentRouteMissing) {
            console.error('[Formidable] jContent registers no route for its content trees: the Forms page cannot show the forms');
        }
    }, [isContentRouteMissing]);

    if (access.loading) {
        return <div style={{display: 'flex', flex: 1, justifyContent: 'center', alignItems: 'center'}}><Loader size="big"/></div>;
    }

    if (access.error) {
        return (
            <EmptyData
                data-sel-role="formidable-access-error"
                icon={<Form size="big" aria-hidden="true"/>}
                title={t('formidable.accessError.title')}
                message={t('formidable.accessError.message', {detail: access.error.message, interpolation: {escapeValue: false}})}
            />
        );
    }

    if (!isAllowed) {
        // With an entry to open, the redirect is on its way.
        return fallback ? null : (
            <EmptyData
                data-sel-role="formidable-no-access"
                icon={<Form size="big" aria-hidden="true"/>}
                title={t('formidable.noAccess.title')}
                message={t('formidable.noAccess.message')}
            />
        );
    }

    if (section === 'results') {
        return <FormResultsApp siteKey={site}/>;
    }

    if (!ContentRoute) {
        return (
            <EmptyData
                data-sel-role="formidable-no-content-route"
                icon={<Form size="big" aria-hidden="true"/>}
                title={t('formidable.noContentRoute.title')}
                message={t('formidable.noContentRoute.message')}
            />
        );
    }

    return <ContentRoute {...routeProps}/>;
};
