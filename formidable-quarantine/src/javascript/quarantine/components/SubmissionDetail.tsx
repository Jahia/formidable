import React, {useEffect, useId} from 'react';
import {Banner, Button, Close, DataTable, Download, Paper, Reload, Separator, Typography} from '@jahia/moonstone';
import type {DataTableColumn} from '@jahia/moonstone/DataTable';
import {useTranslation} from 'react-i18next';
import type {HeldDetail, HeldFile} from '../graphql';
import {
    buttonsFor,
    formatDate,
    formatSize,
    type QuarantineOperation,
    stateOfStored
} from '../quarantine.utils';
import {CheckStatusText, Reason, StateChip, VerdictChip} from './Chips';
import {DETAIL_ID} from './SubmissionsTable';
import {isolated, safeName} from '../download';

interface ActionButtonsProps {
    allowedOperations: readonly string[];
    /** The operation that runs, whose button says so; null when none does. */
    running: QuarantineOperation | null;
    onOperation: (operation: QuarantineOperation) => void;
}

/**
 * The buttons of the operations that the API allows, and no other, in the fixed order: Reject last, set apart. Not a
 * ButtonGroup: it gives every button one colour, and Reject has its own.
 */
export const ActionButtons = ({allowedOperations, running, onOperation}: ActionButtonsProps) => {
    const {t} = useTranslation('formidable-quarantine');
    const operations = buttonsFor(allowedOperations);
    if (operations.length === 0) {
        return (
            <Typography variant="body" className="fmdbq-secondary" data-sel-role="quarantine-no-actions">
                {t('quarantine.detail.noActions')}
            </Typography>
        );
    }

    return (
        <fieldset className="fmdbq-actions">
            <legend className="fmdbq-sr-only">{t('quarantine.detail.actions')}</legend>
            {operations.map(operation => {
                const reject = operation === 'REJECT';
                const busy = running === operation;
                return (
                    <Button
                        key={operation}
                        label={busy ? t(`quarantine.action.busy.${operation}`) : t(`quarantine.action.${operation}`)}
                        color={reject ? 'danger' : 'default'}
                        variant={reject ? 'default' : 'outlined'}
                        className={reject ? 'fmdbq-reject' : undefined}
                        aria-disabled={running !== null}
                        data-sel-role={`quarantine-action-${operation.toLowerCase()}`}
                        onClick={() => {
                            if (running === null) {
                                onOperation(operation);
                            }
                        }}
                    />
                );
            })}
        </fieldset>
    );
};

type CheckRow = HeldFile['checks'][number];

/** The download of the files of a submission, when the API allows it. */
export interface FileDownloads {
    /** True while an operation or a download runs: each button is inert then, and keeps its focus. */
    inert: boolean;
    onDownload: (item: string, name: string) => void;
}

interface FileChecksProps {
    file: HeldFile;
    /** The name of the file with no control or bidi character, as a label or a message says it. */
    name: string;
    /** The accessible name of the Download button. */
    downloadLabel: string;
    language: string;
    downloads?: FileDownloads;
}

const FileChecks = ({file, name, downloadLabel, language, downloads}: FileChecksProps) => {
    const {t} = useTranslation('formidable-quarantine');
    const columns: DataTableColumn<CheckRow>[] = [
        {
            key: 'name',
            label: t('quarantine.detail.check'),
            width: '34%',
            render: ({data}) => (
                <>
                    {data.name}
                    {file.checksListed && data.type === null && (
                        <Typography className="fmdbq-secondary" data-sel-role="quarantine-check-unlisted">
                            {t('quarantine.detail.checkUnlisted')}
                        </Typography>
                    )}
                </>
            )
        },
        {
            key: 'verdict',
            label: t('quarantine.detail.verdict'),
            width: '33%',
            render: ({data}) => (data.verdict ? <VerdictChip verdict={data.verdict}/> : <CheckStatusText status={data.status}/>)
        },
        {
            key: 'reasonCode',
            label: t('quarantine.detail.reason'),
            render: ({data}) => (
                <div className="fmdbq-cell-stack">
                    {data.reasonCode && <code>{data.reasonCode}</code>}
                    {/* text of a remote check: a React text node, never markup */}
                    {data.detail && (
                        <Typography className="fmdbq-secondary" data-sel-role="quarantine-check-detail">
                            {t('quarantine.detail.checkDetail')} <bdi>{data.detail}</bdi>
                        </Typography>
                    )}
                </div>
            )
        }
    ];
    return (
        <div className="fmdbq-block" data-sel-role="quarantine-file">
            {/* focusable from the code alone: the focus falls back here when the Download button is gone */}
            <Typography
                component="h4"
                variant="body"
                weight="bold"
                tabIndex={-1}
                className="fmdbq-file-title"
                data-sel-role="quarantine-file-title"
                data-item={file.item}
            >
                <bdi>{name}</bdi>
            </Typography>
            <dl className="fmdbq-pairs">
                <dt>{t('quarantine.detail.fileType')}</dt>
                <dd>{file.mimeType ?? ''}</dd>
                <dt>{t('quarantine.detail.fileSize')}</dt>
                <dd>{formatSize(file.size, language)}</dd>
            </dl>
            {downloads && file.bytesPresent && (
                <div className="fmdbq-download">
                    <Button
                        variant="outlined"
                        label={t('quarantine.download.button')}
                        aria-label={downloadLabel}
                        icon={<Download aria-hidden="true"/>}
                        aria-disabled={downloads.inert}
                        data-sel-role="quarantine-download"
                        data-item={file.item}
                        onClick={() => {
                            if (!downloads.inert) {
                                downloads.onDownload(file.item, name);
                            }
                        }}
                    />
                </div>
            )}
            {!file.bytesPresent && <Typography className="fmdbq-secondary">{t('quarantine.detail.bytesDeleted')}</Typography>}
            {!file.checksListed && (
                <Typography className="fmdbq-secondary" data-sel-role="quarantine-checks-not-listed">
                    {t('quarantine.detail.checksNotListed')}
                </Typography>
            )}
            {file.checks.length === 0 ? (
                <Typography className="fmdbq-secondary" data-sel-role="quarantine-no-checks">
                    {t(file.checksListed ? 'quarantine.detail.noChecksListed' : 'quarantine.detail.noChecks')}
                </Typography>
            ) : (
                <DataTable
                    enableSorting={false}
                    enablePagination={false}
                    primaryKey="name"
                    data={file.checks}
                    columns={columns}
                    aria-label={t('quarantine.detail.checksTable', {name})}
                    rowProps={{tabIndex: undefined}}
                    className="fmdbq-detail-table"
                />
            )}
        </div>
    );
};

/** A stored state of the audit for a reader: its label when the screen knows it. */
const StoredState = ({stored}: {stored: string}) => {
    const {t} = useTranslation('formidable-quarantine');
    const state = stateOfStored(stored);
    return <>{state ? t(`quarantine.state.${state}`) : stored}</>;
};

const SectionTitle = ({id, children}: {id?: string; children: React.ReactNode}) => (
    <Typography id={id} component="h3" variant="subheading" weight="bold" className="fmdbq-section-title">{children}</Typography>
);

interface AuditRow {
    key: string;
    operation: string;
    user: string | null;
    from: string;
    to: string;
    at: string;
}

const Audit = ({submission, language, titleId}: {submission: HeldDetail; language: string; titleId: string}) => {
    const {t} = useTranslation('formidable-quarantine');
    /** The operation of a record as a reader says it: a download names its file, and a refused one why. */
    const operationOf = (record: HeldDetail['audit'][number]): string => {
        if (record.operation !== 'download') {
            return t(`quarantine.audit.${record.operation}`, {defaultValue: record.operation});
        }

        const file = submission.files.find(one => one.item === record.item);
        const name = safeName(file?.name, record.item ?? '');
        return t(record.reason ? 'quarantine.audit.downloadRefused' : 'quarantine.audit.download', {file: isolated(name)});
    };

    // the audit has no identifier: its order is its key
    const rows: AuditRow[] = submission.audit.map((record, index) => ({
        key: String(index),
        operation: operationOf(record),
        user: record.user,
        from: record.from,
        to: record.to,
        at: record.at
    }));
    const columns: DataTableColumn<AuditRow>[] = [
        {key: 'operation', label: t('quarantine.detail.audit_operation')},
        {key: 'user', label: t('quarantine.detail.audit_user'), render: ({value}) => (value as string | null) ?? t('quarantine.audit.system')},
        {key: 'from', label: t('quarantine.detail.audit_from'), render: ({value}) => <StoredState stored={value as string}/>},
        {key: 'to', label: t('quarantine.detail.audit_to'), render: ({value}) => <StoredState stored={value as string}/>},
        {key: 'at', label: t('quarantine.detail.audit_at'), render: ({value}) => <time dateTime={value as string}>{formatDate(value as string, language)}</time>}
    ];
    return (
        // a scrolling container: the browser makes it a tab stop when its table overflows, and the table is named by
        // the title of the audit
        <div className="fmdbq-scroll-x" data-sel-role="quarantine-audit">
            <DataTable
                enableSorting={false}
                enablePagination={false}
                primaryKey="key"
                data={rows}
                columns={columns}
                aria-labelledby={titleId}
                rowProps={{tabIndex: undefined}}
                className="fmdbq-detail-table"
            />
        </div>
    );
};

const Decision = ({submission, language}: {submission: HeldDetail; language: string}) => {
    const {t} = useTranslation('formidable-quarantine');
    const decision = submission.decision;
    if (!decision) {
        return <Typography className="fmdbq-secondary">{t('quarantine.detail.noDecision')}</Typography>;
    }

    const fileName = submission.files.find(file => file.item === decision.item)?.name ?? decision.item ?? '';
    return (
        <dl className="fmdbq-pairs" data-sel-role="quarantine-decision">
            <dt>{t('quarantine.detail.reason')}</dt>
            <dd><Reason code={decision.reason}/></dd>
            {decision.item && (
                <>
                    <dt>{t('quarantine.detail.decisionFile')}</dt>
                    <dd>{fileName}</dd>
                </>
            )}
            {decision.check && (
                <>
                    <dt>{t('quarantine.detail.check')}</dt>
                    <dd>{decision.check}</dd>
                </>
            )}
            {decision.at && (
                <>
                    <dt>{t('quarantine.detail.at')}</dt>
                    <dd>{formatDate(decision.at, language)}</dd>
                </>
            )}
        </dl>
    );
};

// a plain sentence, not an alert, that never names a setting
function downloadNoteKey(submission: HeldDetail, downloads: FileDownloads | undefined): string | null {
    const waits = submission.state === 'NEEDS_REVIEW' && submission.files.some(file => file.bytesPresent);
    if (!downloads || !waits || submission.canAccessFiles) {
        return null;
    }

    return submission.fileAccess === 'DOWNLOAD' ? 'quarantine.download.noRole' : 'quarantine.download.off';
}

/** The accessible name of each Download button, with the position of the file when two files share a name. */
function downloadLabels(files: readonly HeldFile[], t: (key: string, options?: Record<string, unknown>) => string): Map<string, {name: string; label: string}> {
    const names = files.map(file => safeName(file.name, file.item));
    const labels = new Map<string, {name: string; label: string}>();
    files.forEach((file, index) => {
        const name = names[index];
        const shared = names.filter(other => other === name).length > 1;
        const label = shared
            ? t('quarantine.download.labelPosition', {name, position: index + 1, total: files.length})
            : t('quarantine.download.label', {name});
        labels.set(file.item, {name, label});
    });
    return labels;
}

interface SubmissionDetailProps {
    submission: HeldDetail;
    language: string;
    actions: React.ReactNode;
    /** The download of the files; none when the screen offers no download. */
    downloads?: FileDownloads;
    /** Whether the last operation found the submission changed: the message and its Reload button show. */
    changed: boolean;
    /** The message of an operation with no dialog, Retry or Resume, that failed; null when there is none. */
    failure?: string | null;
    reloading: boolean;
    onReload: () => void;
}

/** The body of the detail: the heading, the state, the changed message, the actions, then the records. */
export const SubmissionDetail = ({submission, language, actions, downloads, changed, failure = null, reloading, onReload}: SubmissionDetailProps) => {
    const {t} = useTranslation('formidable-quarantine');
    const auditTitleId = useId();
    const form = submission.formTitle ?? submission.formId;
    const labels = downloadLabels(submission.files, t);
    const downloadNote = downloadNoteKey(submission, downloads);

    return (
        <>
            <Typography component="h2" variant="heading" weight="bold" tabIndex={-1} id={`${DETAIL_ID}-title`}>
                {t('quarantine.detail.title', {form, date: formatDate(submission.createdAt, language)})}
            </Typography>
            <div className="fmdbq-block"><StateChip state={submission.state}/></div>
            {/* a live region, always mounted, so that the screen reader reads the message when it appears */}
            <div role="alert" data-sel-role="quarantine-changed">
                {changed && (
                    <Banner role="note" variant="danger" title={t('quarantine.changedTitle')} className="fmdbq-block">
                        <Typography>{t('quarantine.changed')}</Typography>
                        <Button
                            label={t('quarantine.reload')}
                            icon={<Reload aria-hidden="true"/>}
                            variant="outlined"
                            isLoading={reloading}
                            className="fmdbq-block"
                            data-sel-role="quarantine-reload"
                            onClick={onReload}
                        />
                    </Banner>
                )}
                {failure && !changed && (
                    <Banner role="note" variant="danger" title={t('quarantine.failedTitle')} className="fmdbq-block" data-sel-role="quarantine-failed">
                        <Typography>{failure}</Typography>
                    </Banner>
                )}
            </div>
            {actions}
            <Separator spacing="medium"/>
            {/* the records of the detail; the Paper of the detail is the scrolling container, a tab stop of the browser */}
            <div>
                <SectionTitle>{t('quarantine.detail.files')}</SectionTitle>
                {submission.files.length === 0 && <Typography className="fmdbq-secondary">{t('quarantine.detail.noFiles')}</Typography>}
                {downloadNote && (
                    <Typography className="fmdbq-secondary" data-sel-role="quarantine-download-off" data-reason={downloadNote.split('.').pop()}>
                        {t(downloadNote)}
                    </Typography>
                )}
                {submission.files.map(file => (
                    <FileChecks
                        key={file.item}
                        file={file}
                        name={labels.get(file.item)?.name ?? file.item}
                        downloadLabel={labels.get(file.item)?.label ?? ''}
                        language={language}
                        downloads={submission.canAccessFiles ? downloads : undefined}
                    />
                ))}

                <Separator spacing="medium"/>
                <SectionTitle>{t('quarantine.detail.decision')}</SectionTitle>
                <Decision submission={submission} language={language}/>

                <Separator spacing="medium"/>
                <SectionTitle id={auditTitleId}>{t('quarantine.detail.audit')}</SectionTitle>
                <Audit submission={submission} language={language} titleId={auditTitleId}/>

                {submission.publicValues && (
                    <>
                        <Separator spacing="medium"/>
                        <SectionTitle>{t('quarantine.detail.values')}</SectionTitle>
                        {submission.publicValues.length === 0 ? <Typography className="fmdbq-secondary">{t('quarantine.detail.valuesDeleted')}</Typography> : (
                            <dl className="fmdbq-pairs" data-sel-role="quarantine-values">
                                {submission.publicValues.map(value => (
                                    <React.Fragment key={value.name}>
                                        <dt>{value.name}</dt>
                                        <dd>{value.values.join(', ')}</dd>
                                    </React.Fragment>
                                ))}
                            </dl>
                        )}
                    </>
                )}

                {submission.sensitiveFields.length > 0 && (
                    <>
                        <Separator spacing="medium"/>
                        <SectionTitle>{t('quarantine.detail.sensitive')}</SectionTitle>
                        <Typography className="fmdbq-secondary">{t('quarantine.detail.sensitiveNote')}</Typography>
                        <ul data-sel-role="quarantine-sensitive">
                            {submission.sensitiveFields.map(name => <li key={name}>{name}</li>)}
                        </ul>
                    </>
                )}
            </div>
        </>
    );
};

interface DetailFrameProps {
    /** Whether the children render the heading of the detail, which names the frame; else the frame names itself. */
    hasHeading: boolean;
    onClose: () => void;
    children: React.ReactNode;
}

/**
 * The frame of the detail: a Moonstone Paper, which renders a section, named by the heading of the detail, closed by
 * its button or by Escape from inside it. It sits in the card of the list, beside the table, as the detail panel of
 * Form Results does. It is not modal: the focus moves freely between the list and the detail.
 */
export const DetailFrame = ({hasHeading, onClose, children}: DetailFrameProps) => {
    const {t} = useTranslation('formidable-quarantine');
    useEffect(() => {
        // the head row of a DataTable is a tab stop that does nothing (TableRow sets tabIndex 0): the tables of the
        // detail take no other patch of useDataTableA11y, as they have no pager
        document.getElementById(DETAIL_ID)?.querySelectorAll('thead tr[tabindex]').forEach(row => row.removeAttribute('tabindex'));
    });

    return (
        <Paper
            id={DETAIL_ID}
            aria-labelledby={hasHeading ? `${DETAIL_ID}-title` : undefined}
            aria-label={hasHeading ? undefined : t('quarantine.detail.region')}
            data-sel-role="quarantine-detail"
            className="fmdbq-detail"
            onKeyDown={event => {
                // Escape inside the detail closes it
                if (event.key === 'Escape' && !event.defaultPrevented) {
                    onClose();
                }
            }}
        >
            <div className="fmdbq-detail-close">
                <Button
                    variant="ghost"
                    icon={<Close aria-hidden="true"/>}
                    aria-label={t('quarantine.detail.close')}
                    data-sel-role="quarantine-detail-close"
                    onClick={onClose}
                />
            </div>
            {children}
        </Paper>
    );
};
