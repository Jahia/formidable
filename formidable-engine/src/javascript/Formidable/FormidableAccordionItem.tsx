import React from 'react';
import {AccordionItem, Form, TreeView, ViewList} from '@jahia/moonstone';
import {useTranslation} from 'react-i18next';
import {useFormidableAccess} from './access';
import {goTo, useJContentPath, useJContentSite} from './jcontent';
import {formsPath, resultsPath, sectionOf} from './paths';

interface FormidableAccordionItemProps extends Omit<React.ComponentProps<typeof AccordionItem>, 'children'> {
    id: string;
    label: string;
}

/**
 * The Formidable accordion: Forms and Results, each shown to a user who holds its permission. Without either,
 * the accordion is not drawn.
 */
export const FormidableAccordionItem = (props: FormidableAccordionItemProps) => {
    const {t} = useTranslation('formidable-engine');
    const site = useJContentSite();
    const path = useJContentPath();
    const access = useFormidableAccess(site);

    if (!access.loading && !access.forms && !access.results) {
        return null;
    }

    const entries = [
        access.forms && {
            id: formsPath(site),
            label: t('formidable.forms.title'),
            iconStart: <Form/>,
            isSelectable: true,
            treeItemProps: {'data-sel-role': 'formidable-forms'}
        },
        access.results && {
            id: resultsPath(site),
            label: t('formidable.results.title'),
            iconStart: <ViewList/>,
            isSelectable: true,
            treeItemProps: {'data-sel-role': 'formidable-results'}
        }
    ].filter(entry => Boolean(entry)) as React.ComponentProps<typeof TreeView>['data'];
    // A form, or a node in it, belongs to Forms.
    const selected = sectionOf(site, path) === 'results' ? resultsPath(site) : formsPath(site);

    return (
        <AccordionItem {...props}>
            {!access.loading && (
                <TreeView
                    isReversed
                    data={entries}
                    selectedItems={[selected]}
                    onClickItem={entry => goTo(entry.id)}
                />
            )}
        </AccordionItem>
    );
};
