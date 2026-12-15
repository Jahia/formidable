import React from 'react';
import {AccordionItem, Form, TreeView, ViewList} from '@jahia/moonstone';
import {useTranslation} from 'react-i18next';
import {useFormidableAccess} from './access';
import {goTo, useJContentPath, useJContentSite} from './jcontent';
import {formsPath, resultsPath, sectionOf} from './paths';

/** An entry of the tree, with the role the tests find it by: Moonstone spreads treeItemProps on the item. */
type Entry = React.ComponentProps<typeof TreeView>['data'][number] & {treeItemProps: {'data-sel-role': string}};

interface FormidableAccordionItemProps extends Omit<React.ComponentProps<typeof AccordionItem>, 'children'> {
    id: string;
    label: string;
}

/**
 * The Formidable accordion: Forms and Results, each shown to a user who holds its permission. Without either,
 * the accordion is not drawn. When the access query fails, the accordion stays, empty: its route shows the error.
 */
export const FormidableAccordionItem = (props: FormidableAccordionItemProps) => {
    const {t} = useTranslation('formidable-engine');
    const site = useJContentSite();
    const path = useJContentPath();
    const access = useFormidableAccess(site);

    if (!access.loading && !access.error && !access.forms && !access.results) {
        return null;
    }

    const entries: Entry[] = [];
    if (access.forms) {
        entries.push({
            id: formsPath(site),
            label: t('formidable.forms.title'),
            iconStart: <Form/>,
            treeItemProps: {'data-sel-role': 'formidable-forms'}
        });
    }

    if (access.results) {
        entries.push({
            id: resultsPath(site),
            label: t('formidable.results.title'),
            iconStart: <ViewList/>,
            treeItemProps: {'data-sel-role': 'formidable-results'}
        });
    }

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
