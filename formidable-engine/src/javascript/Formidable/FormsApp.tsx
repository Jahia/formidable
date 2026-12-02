import React, {useCallback, useState} from 'react';
import {useApolloClient, useQuery} from '@apollo/client';
import {
    Add,
    Banner,
    Button,
    Chip,
    EmptyData,
    Form,
    Header,
    LayoutContent,
    Paper,
    Reload,
    Table,
    TableBody,
    TableBodyCell,
    TableHead,
    TableHeadCell,
    TableRow,
    Typography
} from '@jahia/moonstone';
import {DisplayAction, type DisplayActionsProps} from '@jahia/ui-extender';
import {useTranslation} from 'react-i18next';
import {goTo, useJContentLanguage, useJContentSite} from './jcontent';
import {formidablePath, formsPath, sitePath} from './paths';
import {
    CREATE_FORMIDABLE_FOLDER,
    CREATE_FORMS_FOLDER,
    type FoldersData,
    type FormRow,
    type FormsData,
    GET_FOLDERS,
    GET_FORMS
} from './forms.graphql';

/** The form type that New form creates. */
export const FORM_TYPE = 'fmdb:form';

/** The jContent actions each row offers, shown when they apply: delete, or undelete and delete for good. */
const ROW_ACTIONS = ['delete', 'undelete', 'deletePermanently'];

interface ContentEditorApi {
    create(config: {
        path: string;
        lang: string;
        nodeTypes: string[];
        isFullscreen: boolean;
        createCallback: (node: {path?: string}) => void;
        onClosedCallback: () => void;
    }): void;
}

// Moonstone 2.21 types the content slot as the HTML attribute content too, a string.
const Layout = LayoutContent as React.ComponentType<
    Omit<React.ComponentProps<typeof LayoutContent>, 'content'> & {content: React.ReactNode}
>;

const contentEditor = () =>(globalThis as typeof globalThis & {CE_API?: ContentEditorApi}).CE_API;

const STATUS_COLORS: Record<string, React.ComponentProps<typeof Chip>['color']> = {
    PUBLISHED: 'success',
    MODIFIED: 'warning',
    MARKED_FOR_DELETION: 'danger'
};

/**
 * Forms: the forms of /sites/<site>/formidable/forms. New form creates the folders on first use, opens the
 * Content Editor on a new form, and opens the form in the Page Builder once it is created. A row opens its
 * form; its actions are jContent's own.
 */
export const FormsApp = () => {
    const {t} = useTranslation('formidable-engine');
    const client = useApolloClient();
    const site = useJContentSite();
    const language = useJContentLanguage();
    const [isCreating, setIsCreating] = useState(false);
    const [error, setError] = useState<string | null>(null);

    // errorPolicy 'all': before the first form the folder does not exist, which is an empty list, not an error.
    const {loading, data, refetch} = useQuery<FormsData>(GET_FORMS, {
        variables: {path: formsPath(site), language},
        fetchPolicy: 'network-only',
        errorPolicy: 'all',
        skip: !site
    });
    const forms = data?.jcr?.nodeByPath?.children?.nodes ?? [];

    const ensureFolders = useCallback(async () => {
        const {data: folders} = await client.query<FoldersData>({
            query: GET_FOLDERS,
            variables: {site: sitePath(site)},
            fetchPolicy: 'network-only'
        });
        const formidable = folders?.jcr?.nodeByPath?.formidable?.nodes?.[0];
        if (!formidable) {
            await client.mutate({mutation: CREATE_FORMIDABLE_FOLDER, variables: {site: sitePath(site)}});
        } else if (!formidable.forms?.nodes?.length) {
            await client.mutate({mutation: CREATE_FORMS_FOLDER, variables: {formidable: formidablePath(site)}});
        }
    }, [client, site]);

    const handleNewForm = useCallback(async () => {
        const api = contentEditor();
        if (!api) {
            return;
        }

        setError(null);
        setIsCreating(true);
        try {
            await ensureFolders();
        } catch (e) {
            setError((e as Error).message);
            setIsCreating(false);
            return;
        }

        setIsCreating(false);
        let created: string | undefined;
        api.create({
            path: formsPath(site),
            lang: language,
            nodeTypes: [FORM_TYPE],
            isFullscreen: false,
            createCallback: node => {
                created = node?.path;
            },
            // Once the editor closes, as jContent does for a page: Create another keeps the editor open.
            onClosedCallback: () => {
                if (created) {
                    goTo(created);
                } else {
                    refetch();
                }
            }
        });
    }, [ensureFolders, site, language, refetch]);

    // The layout of jContent's own screens: a header whose toolbar holds the actions, then the list on a card.
    return (
        <Layout
            hasPadding
            isLoading={loading}
            data-sel-role="formidable-forms-app"
            header={(
                <Header
                    title={t('formidable.forms.title')}
                    toolbarLeft={(
                        <>
                            <Button
                                size="default"
                                variant="ghost"
                                icon={<Add/>}
                                label={t('formidable.forms.new')}
                                data-sel-role="formidable-new-form"
                                isDisabled={isCreating || !site}
                                onClick={handleNewForm}
                            />
                            <Button
                                size="default"
                                variant="ghost"
                                icon={<Reload/>}
                                label={t('formidable.forms.refresh')}
                                data-sel-role="formidable-refresh-forms"
                                onClick={() => refetch()}
                            />
                        </>
                    )}
                />
            )}
            content={(
                <Paper style={{display: 'flex', flex: '1 1 auto', flexDirection: 'column', minWidth: 0, minHeight: 0}}>
                    {error && (
                        <Banner variant="danger" title={t('formidable.forms.createError')}>{error}</Banner>
                    )}
                    {forms.length === 0 ? (
                        <EmptyData
                            data-sel-role="formidable-forms-empty"
                            icon={<Form size="big" aria-hidden="true"/>}
                            title={t('formidable.forms.empty')}
                            message={t('formidable.forms.emptyDescription')}
                        />
                    ) : (
                        <FormsTable forms={forms} language={language} onChanged={refetch}/>
                    )}
                </Paper>
            )}
        />
    );
};

interface FormsTableProps {
    forms: FormRow[];
    language: string;
    onChanged: () => unknown;
}

const FormsTable = ({forms, language, onChanged}: FormsTableProps) => {
    const {t} = useTranslation('formidable-engine');

    return (
        <div style={{flex: 1, minHeight: 0, overflow: 'auto'}}>
            <Table data-sel-role="formidable-forms-table">
                <TableHead>
                    <TableRow>
                        <TableHeadCell>{t('formidable.forms.columns.name')}</TableHeadCell>
                        <TableHeadCell>{t('formidable.forms.columns.status')}</TableHeadCell>
                        <TableHeadCell>{t('formidable.forms.columns.lastModified')}</TableHeadCell>
                        <TableHeadCell/>
                    </TableRow>
                </TableHead>
                <TableBody>
                    {forms.map(form => (
                        <FormTableRow key={form.uuid} form={form} language={language} onChanged={onChanged}/>
                    ))}
                </TableBody>
            </Table>
        </div>
    );
};

type RenderProps = React.ComponentProps<DisplayActionsProps['render']>;

/** A jContent action of a row: its label is a key of jContent's own namespace. */
const RowActionButton = (props: RenderProps) => {
    const {t} = useTranslation();
    const {buttonLabel, buttonIcon, isVisible, onClick} = props as RenderProps & {buttonLabel?: string; buttonIcon?: React.ReactElement; isVisible?: boolean};
    if (isVisible === false) {
        return null;
    }

    return (
        <Button
            variant="ghost"
            icon={buttonIcon}
            title={buttonLabel ? t(buttonLabel) : undefined}
            aria-label={buttonLabel ? t(buttonLabel) : undefined}
            onClick={event => onClick?.(props, event)}
        />
    );
};

interface FormTableRowProps {
    form: FormRow;
    language: string;
    onChanged: () => unknown;
}

const FormTableRow = ({form, language, onChanged}: FormTableRowProps) => {
    const {t} = useTranslation('formidable-engine');
    const status = form.aggregatedPublicationInfo?.publicationStatus ?? 'NOT_PUBLISHED';
    const lastModified = form.lastModified?.value ? new Date(form.lastModified.value).toLocaleString(language) : '';

    return (
        <TableRow
            data-sel-role="formidable-form-row"
            data-form-path={form.path}
            style={{cursor: 'pointer'}}
            onClick={() => goTo(form.path)}
        >
            <TableBodyCell>
                <Typography weight="bold">{form.displayName || form.name}</Typography>
            </TableBodyCell>
            <TableBodyCell>
                <Chip color={STATUS_COLORS[status] ?? 'default'} label={t(`formidable.forms.status.${status}`, {defaultValue: status})}/>
            </TableBodyCell>
            <TableBodyCell>
                <Typography variant="caption">
                    {[lastModified, form.lastModifiedBy?.value].filter(Boolean).join(' · ')}
                </Typography>
            </TableBodyCell>
            <TableBodyCell>
                {/* jContent's actions; a click on one must not open the form */}
                <div style={{display: 'flex', justifyContent: 'flex-end'}} onClick={event => event.stopPropagation()}>
                    {ROW_ACTIONS.map(actionKey => (
                        <DisplayAction
                            key={actionKey}
                            actionKey={actionKey}
                            path={form.path}
                            onDeleted={onChanged}
                            render={RowActionButton}
                        />
                    ))}
                </div>
            </TableBodyCell>
        </TableRow>
    );
};
