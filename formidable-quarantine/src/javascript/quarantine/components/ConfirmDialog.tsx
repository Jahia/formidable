import React, {useEffect, useId, useRef} from 'react';
import {Banner, Button, Modal, ModalBody, ModalFooter, ModalHeader, Typography, Warning} from '@jahia/moonstone';
import {useTranslation} from 'react-i18next';

export type ConfirmedOperation = 'RELEASE' | 'REJECT' | 'DOWNLOAD';

interface ConfirmDialogProps {
    operation: ConfirmedOperation;
    /** The form and the date of the submission, as its heading names it; for a download, the name of the file. */
    subject: string;
    busy: boolean;
    /** The message of a failure that kept the dialog open; null when there is none. */
    failure: string | null;
    /** A refusal that no retry mends: the confirm button stays, inert, and only Cancel remains. */
    blocked?: boolean;
    /** Cancel and Escape work while the request runs: the caller aborts it. A download changes nothing to abort. */
    cancelWhileBusy?: boolean;
    /** What runs, said by the status region of the dialog; empty when nothing does. */
    progress?: string;
    onConfirm: () => void;
    onCancel: () => void;
}

/** Focuses the Cancel button of the footer: the Moonstone Button takes no ref, so it is found by its role attribute. */
const focusCancel = (footer: HTMLElement | null) => {
    requestAnimationFrame(() => footer?.querySelector<HTMLButtonElement>('[data-sel-role="quarantine-confirm-cancel"]')?.focus());
};

/**
 * The confirm dialog of Release, Reject and Download: a Moonstone Modal, an alert dialog named by its title and
 * described by its text. Cancel comes first and takes the first focus, so that Enter never confirms by accident.
 * Escape and a press outside cancel, except while a request that cannot be aborted runs: the confirm button then says
 * what runs and ignores a second press. The Modal returns the focus on close; the screen then moves it where the
 * operation left the page.
 */
export const ConfirmDialog = ({
    operation, subject, busy, failure, blocked = false, cancelWhileBusy = false, progress = '', onConfirm, onCancel
}: ConfirmDialogProps) => {
    const {t} = useTranslation('formidable-quarantine');
    const footerRef = useRef<HTMLDivElement | null>(null);
    const descriptionId = useId();
    const reject = operation === 'REJECT';
    const download = operation === 'DOWNLOAD';
    const title = t(`quarantine.confirm.${operation}.title`);
    const cancellable = !busy || cancelWhileBusy;

    useEffect(() => {
        focusCancel(footerRef.current);
    }, []);

    useEffect(() => {
        // a failure hands the focus back to Cancel, which stays the safe choice
        if (failure) {
            focusCancel(footerRef.current);
        }
    }, [failure]);

    return (
        <Modal
            isOpen
            size="small"
            role="alertdialog"
            // the Modal names itself by its own id: the title names it instead
            aria-labelledby={undefined}
            aria-label={title}
            aria-describedby={descriptionId}
            data-sel-role={`quarantine-confirm-${operation.toLowerCase()}`}
            onOpenChange={open => {
                if (!open && cancellable) {
                    onCancel();
                }
            }}
        >
            <>
                <ModalHeader title={title}/>
                <ModalBody>
                    <div className={download ? 'fmdbq-warning' : undefined}>
                        {/* the warning is in the text; the icon is a second cue, not the only one */}
                        {download && <Warning aria-hidden="true" className="fmdbq-warning-icon"/>}
                        <Typography id={descriptionId} variant="body">
                            {t(`quarantine.confirm.${operation}.description`, {subject})}
                        </Typography>
                    </div>
                    {/* always mounted and empty at first, apart from the alert: says what runs */}
                    <output aria-live="polite" className="fmdbq-sr-only" data-sel-role="quarantine-confirm-progress">{progress}</output>
                    <div role="alert" data-sel-role="quarantine-confirm-failure">
                        {failure && <Banner role="note" variant="danger" title={t('quarantine.failedTitle')}>{failure}</Banner>}
                    </div>
                </ModalBody>
                <ModalFooter ref={footerRef} className="fmdbq-modal-footer">
                    <Button
                        size="big"
                        variant="outlined"
                        label={t('quarantine.confirm.cancel')}
                        aria-disabled={!cancellable}
                        data-sel-role="quarantine-confirm-cancel"
                        onClick={() => {
                            if (cancellable) {
                                onCancel();
                            }
                        }}
                    />
                    <Button
                        size="big"
                        color={reject ? 'danger' : 'accent'}
                        className={reject ? 'fmdbq-reject' : undefined}
                        label={busy ? t(`quarantine.action.busy.${operation}`) : t(`quarantine.action.${operation}`)}
                        aria-disabled={busy || blocked}
                        data-sel-role="quarantine-confirm-ok"
                        onClick={() => {
                            if (!busy && !blocked) {
                                onConfirm();
                            }
                        }}
                    />
                </ModalFooter>
            </>
        </Modal>
    );
};
