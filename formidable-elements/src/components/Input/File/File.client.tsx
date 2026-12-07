import {type ChangeEvent, useEffect, useRef, useState} from 'react';
import clsx from 'clsx';
import {fileKey, fileMessagesOf, formatFileSize} from '~/utils/fileUtils';
import {useTranslation} from "react-i18next";
import type {FileTypes} from '~/utils/fileTypes.server';
import {clearFieldError, showFieldError, updateDescribedBy} from '~/utils/validationUtils';
import {refusedFileKeys} from '~/utils/uploadRefusals';
import {buildAcceptAttr} from './fileAccept';
import {allowedFormatsAttribute, type FieldLimits, type SelectionMessage, selectFiles, selectionMessage} from './fileSelection';

interface FileInputProps {
	inputId: string;
	inputName: string;
	/** What the field accepts, from the engine: the types the server lets through and their extensions (Tika's). */
	fileTypes?: FileTypes;
	/** The effective size limit of one file, in bytes, from the engine: the lower of the field's and the server's. */
	maxFileSizeBytes?: number;
	/** The effective number of files of the field, from the engine: one when multiple is off. */
	maxFiles?: number;
	multiple?: boolean;
	required?: boolean;
	describedBy?: string;
	validationAttributes?: Record<string, string | undefined>;
}

/**
 * What the region of the field says. `spoken` when no file is left: the field's error shows the message, and the
 * region only reads it. `seq` renews the node, so that the same message twice is read twice.
 */
interface Notice extends SelectionMessage {
	spoken: boolean;
	seq: number;
}

/** A refusal of the server that names a file holds while that very file is still selected: a new file of that name lifts it. */
const holdsServerRefusal = (input: HTMLInputElement, files: File[]): boolean => {
	const refused = refusedFileKeys(input);
	return files.some(file => refused.includes(fileKey(file)));
};

/**
 * Lifts the validity this field set and the error drawn for it, unless the server refused a file still selected. The
 * form's own change listener runs first, too early to do it.
 */
const liftError = (input: HTMLInputElement, files: File[]) => {
	if (holdsServerRefusal(input, files)) return;
	delete input.dataset.fmdbRefusedFiles;
	input.setCustomValidity("");
	clearFieldError(input);
};

export default function FileInput(
	{
		inputId,
		inputName,
		fileTypes = {shown: {}, recognised: {}},
		maxFileSizeBytes,
		maxFiles,
		multiple,
		required,
		describedBy,
		validationAttributes
	}: Readonly<FileInputProps>
) {
	const [selectedFiles, setSelectedFiles] = useState<FileList | null>(null);
	const [notice, setNotice] = useState<Notice | null>(null);
	// A form reset rewrites the children of an output: a new key gives React a new node instead.
	const [resetCount, setResetCount] = useState(0);
	const noticeSeqRef = useRef(0);
	// After a removal, the rank of the chip whose remove button takes the focus: the removed button is gone.
	const focusAfterRemovalRef = useRef<number | null>(null);
	const fileInputRef = useRef<HTMLInputElement>(null);
	const selectedFilesRef = useRef<HTMLDivElement>(null);
	const {t, i18n} = useTranslation('formidable-elements', {keyPrefix: 'fmdb_inputFile'});
	const noticeId = `${inputId}-selection-note`;
	const limits: FieldLimits = {fileTypes, maxFileSizeBytes, maxFiles};

	const announce = (message: SelectionMessage | null, spoken = false) => {
		noticeSeqRef.current += 1;
		setNotice(message ? {...message, spoken, seq: noticeSeqRef.current} : null);
	};

	// The chip list is React state: a native form reset — the Reset button, or the form
	// coming back after a successful submission — empties the input but not the list,
	// and the visitor would believe the previous file is still attached (#288).
	useEffect(() => {
		const formElement = fileInputRef.current?.form;
		if (!formElement) {
			return;
		}

		const handleReset = () => {
			if (fileInputRef.current) {
				delete fileInputRef.current.dataset.fmdbRefusedFiles;
				fileInputRef.current.setCustomValidity("");
			}
			noticeSeqRef.current += 1;
			setNotice(null);
			setResetCount(count => count + 1);
			setSelectedFiles(null);
		};
		formElement.addEventListener('reset', handleReset);
		return () => formElement.removeEventListener('reset', handleReset);
	}, []);

	// Dismissing the picker fires cancel, not change: with no file selected, it lifts the field's error as an empty
	// selection does, so that a field whose only file was refused does not stay blocked.
	useEffect(() => {
		const input = fileInputRef.current;
		if (!input) return;

		const handleCancel = () => {
			if (input.files && input.files.length > 0) return;
			liftError(input, []);
			noticeSeqRef.current += 1;
			setNotice(null);
		};
		input.addEventListener('cancel', handleCancel);
		return () => input.removeEventListener('cancel', handleCancel);
	}, []);

	// A selection notice the field keeps is read again when the visitor comes back to it; a spoken one is the error's,
	// and a removal is said once. Written on the element, which the validation also writes to.
	const describesInput = notice !== null && !notice.spoken && notice.lines.length > 0;
	useEffect(() => {
		if (fileInputRef.current) {
			updateDescribedBy(fileInputRef.current, noticeId, describesInput);
		}
	}, [noticeId, describesInput]);

	// After a removal, the focus goes to the next chip's remove button, else the previous one, else the input.
	useEffect(() => {
		const rank = focusAfterRemovalRef.current;
		if (rank === null) return;
		focusAfterRemovalRef.current = null;
		const buttons = selectedFilesRef.current?.querySelectorAll<HTMLButtonElement>('.fmdb-file-remove') ?? [];
		const target = buttons.length > 0 ? buttons[Math.min(rank, buttons.length - 1)] : fileInputRef.current;
		target?.focus();
	}, [selectedFiles]);

	const syncInputFiles = (files: File[]) => {
		if (!fileInputRef.current) return;

		// FileList is read-only: DataTransfer is the only standard DOM API that builds one.
		const dt = new DataTransfer();
		files.forEach(file => dt.items.add(file));
		fileInputRef.current.files = dt.files;
		setSelectedFiles(dt.files.length > 0 ? dt.files : null);
	};

	const handleFileChange = (event: ChangeEvent<HTMLInputElement>) => {
		const input = event.currentTarget;
		const newFiles = Array.from(input.files ?? []);

		if (newFiles.length === 0) {
			if (!multiple || !selectedFiles || selectedFiles.length === 0) {
				liftError(input, []);
				announce(null);
				setSelectedFiles(null);
			}

			return;
		}

		const previousFiles = multiple && selectedFiles ? Array.from(selectedFiles) : [];
		const selection = selectFiles(previousFiles, newFiles, limits);
		const message = selectionMessage(selection, t, i18n.language, fileMessagesOf(input));
		syncInputFiles(selection.kept);

		if (!message) {
			liftError(input, selection.kept);
			announce(null);
			return;
		}

		if (selection.kept.length === 0) {
			// No file left: the field is in error and blocks the submission. The error shows under the field; the
			// region reads it.
			const blockingMessage = message.lines.join(" ");
			delete input.dataset.fmdbRefusedFiles;
			input.setCustomValidity(blockingMessage);
			showFieldError(input, blockingMessage, {live: false});
			announce(message, true);
			return;
		}

		// Some files kept: the region says what was left out.
		liftError(input, selection.kept);
		announce(message);
	};

	const removeFile = (index: number) => {
		if (!selectedFiles || !fileInputRef.current) return;

		const files = Array.from(selectedFiles);
		const removed = files[index];
		const remaining = files.filter((_, i) => i !== index);
		focusAfterRemovalRef.current = index;
		syncInputFiles(remaining);
		liftError(fileInputRef.current, remaining);
		announce({lead: t("fileRemoved", {name: removed.name, interpolation: {escapeValue: false}}), lines: []});
	};

	const acceptAttr = buildAcceptAttr(fileTypes);

	return (
		<div className="fmdb-file-input-container">
			<input
				ref={fileInputRef}
				type="file"
				id={inputId}
				name={inputName}
				className="fmdb-form-control"
				accept={acceptAttr}
				multiple={multiple}
				required={required}
				aria-describedby={describedBy}
				onChange={handleFileChange}
				// read by the submission, to give a type refusal of the server (FMDB-010) the field's own message
				data-fmdb-allowed-formats={allowedFormatsAttribute(fileTypes)}
				{...(validationAttributes ?? {})}
			/>

			{/* Always in the page: a live region inserted with its text is often not read. An output holds phrasing
			    content only: the lines are spans, each on its own line. */}
			<output
				key={resetCount}
				id={noticeId}
				// the implicit status role of an output is not live in every screen reader: said once more
				aria-live="polite"
				className={clsx("fmdb-file-selection-note", notice?.spoken && "fmdb-file-selection-note-spoken")}
			>
				{notice && (
					<span key={notice.seq}>
						<span className="fmdb-file-selection-lead">{notice.lead}</span>
						{notice.lines.map(line => <span key={line} className="fmdb-file-selection-problem">{line}</span>)}
					</span>
				)}
			</output>

			{selectedFiles && selectedFiles.length > 0 && (
				<div className="fmdb-selected-files" ref={selectedFilesRef}>
					<h4 className="fmdb-selected-files-title">{t("selectedFiles")}</h4>
					<ul className="fmdb-file-list">
						{Array.from(selectedFiles).map((file, index) => (
							<li key={fileKey(file)} className="fmdb-file-item">
								<div className="fmdb-file-info">
									<span className="fmdb-file-name">{file.name}</span>
									<span className="fmdb-file-size">({formatFileSize(file.size)})</span>
								</div>
								{multiple && (
									<button
										type="button"
										className="fmdb-file-remove"
										onClick={() => removeFile(index)}
										aria-label={`${t("removeFile")} ${file.name}`}
									>
										×
									</button>
								)}
							</li>
						))}
					</ul>
				</div>
			)}
		</div>
	);
}
