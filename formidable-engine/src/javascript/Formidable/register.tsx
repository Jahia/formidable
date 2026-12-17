import React from 'react';
import {Form} from '@jahia/moonstone';
import {registry} from '@jahia/ui-extender';
import {MODULE} from './access';
import {FormidableAccordionItem} from './FormidableAccordionItem';
import {FormidableRoute} from './FormidableRoute';
import {FORMIDABLE_MODE, formsPath, pathFromUrl} from './paths';

/** The picker of a form reference (fmdb_formReference.json of formidable-elements). */
const FORM_PICKER = 'formidableForm';

/** The mixin of every form type, fmdb:form and the form type of another module. */
const FORM_ROOT = 'fmdbmix:formRoot';

type TableConfig = Record<string, unknown>;

/**
 * The Formidable accordion of jContent, after Pages, Content folders and Media, on the model of the Forms
 * accordion of Jahia Forms. It extends jContent's content-tree accordion, so jContent's own route lists the forms
 * folder, with its header, actions and table, and opens a form; the accordion draws its own tree and the Results
 * page.
 */
export const registerFormidableAccordion = () => {
    const parent = registry.get('accordionItem', 'renderDefaultContentTrees') as {tableConfig?: TableConfig} | undefined;
    const contentFolders = registry.get('accordionItem', 'content-folders') as {tableConfig?: TableConfig} | undefined;
    registry.add('accordionItem', FORMIDABLE_MODE, parent ?? {}, {
        targets: ['jcontent:75'],
        icon: <Form/>,
        label: 'formidable-engine:formidable.title',
        rootPath: formsPath('{site}'),
        requireModuleInstalledOnSite: MODULE,
        isEnabled: (siteKey: string) => siteKey !== 'systemsite',
        component: FormidableAccordionItem,
        routeComponent: FormidableRoute,
        getPath: pathFromUrl,
        // jContent's own type filter and columns: the table serves every path of the accordion, the forms folder,
        // which takes forms only, and the lists and fields inside a form
        tableConfig: {
            ...parent?.tableConfig,
            viewSelector: contentFolders?.tableConfig?.viewSelector,
            // An empty folder shows jContent's empty state, not the drop zone of a site import
            uploadType: undefined
        }
    });
};

/**
 * The picker of a form reference: the Forms of the accordion first, then the content folders and the pages,
 * where the forms created before the accordion stay.
 */
export const registerFormPicker = () => {
    registry.add('pickerConfiguration', FORM_PICKER, {
        searchContentType: FORM_ROOT,
        selectableTypesTable: [FORM_ROOT],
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
        rootPath: formsPath('{site}'),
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
