import React from 'react';
import {Form} from '@jahia/moonstone';
import {registry} from '@jahia/ui-extender';
import {MODULE} from './access';
import {FormidableAccordionItem} from './FormidableAccordionItem';
import {FormidableRoute} from './FormidableRoute';
import {FORMIDABLE_MODE, pathFromUrl, urlPathPart} from './paths';

/** The picker of a form reference (fmdb_formReference.json of formidable-elements). */
export const FORM_PICKER = 'formidableForm';

/**
 * The Formidable accordion of jContent, after Pages, Content folders and Media, on the model of the Forms
 * accordion of Jahia Forms. It extends jContent's content-tree accordion, so a form opens in jContent's own
 * route, and draws its own entries and pages.
 */
export const registerFormidableAccordion = () => {
    registry.add('accordionItem', FORMIDABLE_MODE, registry.get('accordionItem', 'renderDefaultContentTrees') ?? {}, {
        targets: ['jcontent:75'],
        icon: <Form/>,
        label: 'formidable-engine:formidable.title',
        rootPath: '/sites/{site}/formidable/forms',
        requireModuleInstalledOnSite: MODULE,
        isEnabled: (siteKey: string) => siteKey !== 'systemsite',
        component: FormidableAccordionItem,
        routeComponent: FormidableRoute,
        getPath: (site: string, pathElements: string[]) => pathFromUrl(site, pathElements),
        getUrlPathPart: (site: string, path: string) => urlPathPart(site, path)
    });
};

/**
 * The picker of a form reference: the Forms of the accordion first, then the content folders and the pages,
 * where the forms created before the accordion stay.
 */
export const registerFormPicker = () => {
    registry.add('pickerConfiguration', FORM_PICKER, {
        searchContentType: 'fmdb:form',
        selectableTypesTable: ['fmdb:form'],
        accordions: ['picker-content-folders', 'picker-pages']
    });

    const contentFolders = registry.get('accordionItem', 'picker-content-folders') as
        {treeConfig?: Record<string, unknown>; tableConfig?: Record<string, unknown>} | undefined;
    if (!contentFolders) {
        return;
    }

    registry.add('accordionItem', 'picker-formidable-forms', contentFolders, {
        targets: [`${FORM_PICKER}:40`],
        icon: <Form/>,
        label: 'formidable-engine:formidable.forms.title',
        rootPath: '/sites/{site}/formidable/forms',
        treeConfig: {
            ...contentFolders.treeConfig,
            rootLabel: 'formidable-engine:formidable.forms.title',
            selectableTypes: ['fmdb:formsFolder'],
            openableTypes: ['fmdb:formsFolder']
        },
        tableConfig: {
            ...contentFolders.tableConfig,
            openableTypes: ['fmdb:formsFolder']
        }
    });
};
