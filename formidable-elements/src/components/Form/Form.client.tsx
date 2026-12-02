import {useEffect, useRef, useState} from 'react';
import clsx from "clsx";
import classes from './Form.client.module.css';
import '~/design/buttons.css';
import '~/design/validation.css';
import '~/design/logic.css';
import '~/design/prefill.css';
import '~/design/authoring.css';
import '~/design/visualEdit.css';
import '~/design/matrix.css';
import '~/design/oneAtATime.css';
import {type FormProps} from './types';
import Spinner from '~/design/Spinner';
import Captcha from './Captcha.client';
import {useTranslation} from "react-i18next";
import {useMultiStep} from '~/hooks/useMultiStep';
import {useScreens} from '~/hooks/useScreens';
import {reportInvalidInputs, useCustomFormValidation, validateInputs} from '~/hooks/useCustomFormValidation';
import {useFieldActions} from '~/hooks/useFieldActions';
import {useFormSubmission} from '~/hooks/useFormSubmission';

/**
 * Dispatched on the form element once the island has mounted and taken the form over (noValidate set,
 * listeners attached). Detail: {formId}. Until it fires, the form is the server's plain HTML.
 */
export const READY_EVENT = 'formidable:ready';

/**
 * Dispatched on the form element once a reset has been applied — the visitor's Reset button, or the one
 * the island performs after an accepted submission. Detail: {formId}. It fires after the browser restored
 * the default values, not with the native `reset` event, which fires before.
 */
export const RESET_EVENT = 'formidable:reset';

/**
 * Dispatched on the form element when the visitor asks for another form from the message that followed a
 * submission. Detail: {formId}. The form is the same element, emptied: what a script put in it at page
 * load — a prefill script, for example — is gone, and this is what tells it to do its work again.
 */
export const NEW_FORM_EVENT = 'formidable:newForm';

// D10: a required sourced choice field whose source failed renders this marker
// server-side; the form must not be submittable while it is present.
const BLOCKING_SOURCE_ERROR_SELECTOR = '[data-fmdb-source-error="blocking"]';

export default function Form({
	intro,
	submissionMessage,
	errorMessage,
	maintenanceMessage,
	submitActionUrl,
	fieldActionUrl,
	isSubmitDisabled = false,
	isEditMode = false,
	showResetBtn = false,
	showNewFormBtn = false,
	showTryAgainBtn = false,
	submitBtnLabel,
	resetBtnLabel,
	newFormBtnLabel,
	tryAgainBtnLabel,
	previousBtnLabel,
	nextBtnLabel,
	showStepsNav = true,
	formExperience,
	formId,
	formTitle,
	locale,
	stepLabels,
	stepIds,
	captcha,
	children
}: Readonly<FormProps>) {
	const formRef = useRef<HTMLFormElement>(null);
	const {t} = useTranslation('formidable-elements', {keyPrefix: 'fmdb_form'});
	// The file field's own messages, for an upload refusal the server names a field of
	const {t: tFile} = useTranslation('formidable-elements', {keyPrefix: 'fmdb_inputFile'});
	// One field or fieldset per screen (docs/architecture/one-at-a-time.md); authoring keeps the flat form.
	const isOneAtATime = formExperience === 'oneAtATime' && !isEditMode;
	const advanceHintId = `fmdb-advance-hint-${formId}`;
	const [hasBlockingSourceError, setHasBlockingSourceError] = useState(false);

	// Contributor-configurable maintenance message (fmdbmix:responses), shown when a
	// submission hits FMDB-014 (mode switched between render and submit); the bundle
	// text keeps covering forms created before the property existed.
	const maintenanceText = maintenanceMessage || t('maintenanceUnavailable');

	useEffect(() => {
		if (formRef.current) {
			formRef.current.noValidate = true;
			// The marker is rendered server-side inside the island children: it can only
			// be read from the DOM once mounted, hence the state initialization here.
			// eslint-disable-next-line @eslint-react/hooks-extra/no-direct-set-state-in-use-effect
			setHasBlockingSourceError(Boolean(formRef.current.querySelector(BLOCKING_SOURCE_ERROR_SELECTOR)));
			// The island is in charge from here: a script that writes into the fields (a prefill
			// script) waits for this, so that no island resets what it wrote. The twin of
			// formidable:submitted — bubbling, the form's UUID in the detail, nothing else.
			formRef.current.dispatchEvent(new CustomEvent(READY_EVENT, {bubbles: true, detail: {formId}}));
		}
	}, [formId]);

	// A reset empties the form, so whatever a script had written into it is gone — a prefill script's values
	// included. The native event fires BEFORE the browser restores the defaults, so the announcement waits
	// for the end of the task: a listener that fills the form again must not be undone by the reset itself.
	useEffect(() => {
		const form = formRef.current;
		if (!form) {
			return;
		}

		const announce = () => {
			setTimeout(() => form.dispatchEvent(new CustomEvent(RESET_EVENT, {bubbles: true, detail: {formId}})), 0);
		};
		form.addEventListener('reset', announce);
		return () => form.removeEventListener('reset', announce);
	}, [formId]);

	const {
		currentStep,
		setCurrentStep,
		visibleStepIndices,
		isFirstVisibleStep,
		isLastStep,
		isMultiStep,
		handleNext,
		handlePrevious,
		stepIndexOf,
	} = useMultiStep({formRef, stepIds, disabled: isEditMode});

	// A refused control to bring on screen: the step holding it, then the focus — once the spinner has
	// gone, since a hidden control cannot take the focus. A fresh object each time, so the same control
	// refused twice is revealed twice.
	const [reveal, setReveal] = useState<{control: HTMLElement} | null>(null);

	useCustomFormValidation({formRef});
	// The field actions (docs/architecture/field-actions.md): asked as the visitor leaves a field that
	// carries some, and settled before the submission below. Off while authoring, like the logic.
	const {settleFieldActions, refusedControls} = useFieldActions({
		formRef,
		fieldActionUrl,
		enabled: !isEditMode && !!fieldActionUrl,
		labels: {checking: t('checking')},
	});

	// Leaving a step, or a screen of One-at-a-time: its constraints, then its field actions — the blur-checked
	// values again (free, the engine's cache) and the ones set to run at submission, asked now, when the visitor
	// leaves. A refusal keeps the visitor there, the message under the field, the field focused.
	const validateLeaving = async (element: HTMLElement): Promise<boolean> => {
		if (!validateInputs(element)) return false;
		const refused = await settleFieldActions(element);
		if (refused) setReveal({control: refused});
		return !refused;
	};

	const validateCurrentStep = async (): Promise<boolean> => {
		const current = formRef.current?.querySelectorAll<HTMLElement>('[data-fmdb-step]')[currentStep];
		return current ? validateLeaving(current) : true;
	};

	const {
		isFirstScreen,
		isLastScreen,
		handleNext: handleNextScreen,
		handlePrevious: handlePreviousScreen,
		showScreenOf,
		goToStart,
	} = useScreens({
		formRef,
		enabled: isOneAtATime,
		isMultiStep,
		currentStep,
		visibleStepIndices,
		setCurrentStep,
		validate: validateLeaving,
		advanceHintId,
	});

	// What Previous and Next move between: the screens in One-at-a-time, the steps otherwise. The last page is
	// where the form is sent from, and an accepted submission starts again at the first one.
	const isPaged = isMultiStep || isOneAtATime;
	const pages = isOneAtATime
		? {isFirst: isFirstScreen, isLast: isLastScreen, next: handleNextScreen, previous: handlePreviousScreen, restart: goToStart}
		: {isFirst: isFirstVisibleStep, isLast: isLastStep, next: () => handleNext(validateCurrentStep), previous: handlePrevious, restart: setCurrentStep};

	const {
		message,
		messageType,
		isLoading,
		isCaptchaValid,
		setIsCaptchaValid,
		captchaRef,
		handleSubmit,
		showForm,
	} = useFormSubmission({
		formId,
		submitActionUrl,
		submissionMessage,
		errorMessage,
		locale,
		captcha,
		isMultiStep: isPaged,
		isLastStep: pages.isLast,
		setCurrentStep: pages.restart,
		labels: {
			captchaRequired: t('captchaRequired'),
			errorCode: code => t('errorCode', {code}),
			actionsProgress: (completed, total) => t('actionsProgress', {completed, total}),
			maintenanceUnavailable: maintenanceText,
			// text, never HTML: the file name comes back from the request (the box escapes what it renders)
			upload: {
				fileTooLarge: (name, limit) => tFile('fileTooLarge', {name, limit, interpolation: {escapeValue: false}}),
				fieldTooManyFiles: max => tFile('tooManyFiles', {count: max}),
				fileType: (invalidFormats, allowedTypes) => allowedTypes === ''
					? tFile('noAcceptedType')
					: tFile('singleInvalidFile', {invalidFormats, allowedTypes, interpolation: {escapeValue: false}}),
				requestTooManyFiles: max => t('uploadTooManyFiles', {count: max}),
				requestTooLarge: t('uploadRequestTooLarge'),
				tooMuchData: t('uploadTooManyParts'),
			},
		},
		onRefused: control => setReveal({control}),
	});

	// A refused control — the settle before a submission or the next step, or the pipeline's FMDB-015 —
	// is brought on screen and focused once the form is back on screen: the spinner hides it
	// (display:none) while a request runs, and a step other than the current one is hidden too, so the
	// step is shown first and the focus follows on the next run, once the step's display has changed.
	// An effect of the island's state, which no call inside a request could time.
	useEffect(() => {
		if (!reveal || isLoading) return;
		const step = stepIndexOf(reveal.control);
		if (step !== null && step !== currentStep) {
			setCurrentStep(step);
			return;
		}
		// then the screen holding it, in One-at-a-time — shown at once, the focus follows
		showScreenOf(reveal.control);
		reveal.control.focus();
		// eslint-disable-next-line @eslint-react/hooks-extra/no-direct-set-state-in-use-effect -- the reveal is consumed once the focus has landed
		setReveal(null);
	}, [reveal, isLoading, currentStep, stepIndexOf, setCurrentStep, showScreenOf]);

	// Another form, after an accepted submission: the island emptied it on the 2xx, so a script that
	// filled it at page load — a prefill script — is told to do its work again. Only this path
	// says it: after an error the form keeps everything the visitor typed (see below), and a script
	// told the form was new would write over their corrections.
	const startAnother = () => {
		showForm();
		formRef.current?.dispatchEvent(new CustomEvent(NEW_FORM_EVENT, {bubbles: true, detail: {formId}}));
	};

	// A field action's refusal on screen: Submit waits, and Next when the current step holds the refusal — a
	// click would only meet it again. Not in One-at-a-time, where the step holds screens the visitor cannot see:
	// Next settles the field actions of its screen anyway. Not while a check runs: the click that leaves the last field is what
	// starts its blur check, and a button disabled by it would drop that very click; the settle awaits the
	// check instead, and a second click meanwhile is ignored (docs/architecture/field-actions.md, "The browser").
	const hasBlockingRefusal = refusedControls.length > 0;
	// Where the form is sent from: its last page, or the form itself.
	const isOnLastScreen = !isPaged || pages.isLast;
	const isSubmitBlocked = isLoading || isSubmitDisabled || hasBlockingSourceError || hasBlockingRefusal
		|| (!!captcha && isOnLastScreen && !isCaptchaValid);
	const isNextBlocked = isLoading
		|| (!isOneAtATime && refusedControls.some(control => stepIndexOf(control) === currentStep));
	const submitBlockedTitle = isSubmitDisabled ? t('editModeSubmitDisabled') : undefined;
	const showCaptcha = !!captcha && isOnLastScreen;
	// Reset, when the author shows it, on a form without steps: next to Submit, on the last screen in One-at-a-time.
	const resetButton = showResetBtn && !isMultiStep && (
		<button type="reset" className="fmdb-btn fmdb-btn-secondary" disabled={isLoading}>
			{resetBtnLabel || t('resetBtn')}
		</button>
	);

	// Sending: the whole form's constraints, then every field action of the form with the submit
	// trigger — asked only when every constraint holds, so a refused value is never sent to a provider
	// for nothing. A refusal, or the first control that fails a constraint, is brought on screen, whatever
	// step or screen holds it.
	const validateForm = async (form: HTMLFormElement): Promise<boolean> => {
		const invalid = reportInvalidInputs(form);
		if (invalid) {
			setReveal({control: invalid});
			return false;
		}
		const refused = await settleFieldActions(form);
		if (refused) setReveal({control: refused});
		return !refused;
	};

	const hasMessage = message && messageType;
	// Contributor rich text is trusted, as in every other view of the module (step
	// intro, compact view, help text) and everywhere else in Jahia. The previous
	// client-only sanitize was a no-op on the SSR pass that actually produces the
	// markup, so it could only cause hydration mismatches, not safety.
	const introHtml = intro ?? '';
	const messageHtml = message ?? '';

	return (
		<>
			{isLoading && (
				<Spinner
					overlay
					text={messageType === null ? t('submitting') : t('loading')}
					className="fmdb-spinner"
				/>
			)}

			{hasMessage && !isLoading &&
				<div className={clsx(`fmdb-message fmdb-message-${messageType}`, classes.message)} role="alert">
					<div className="fmdb-message-content">
						<div dangerouslySetInnerHTML={{__html: messageHtml}}/>
						{messageType === 'success' && showNewFormBtn && (
							<button
								type="button"
								className="fmdb-btn fmdb-btn-secondary fmdb-new-form-btn"
								onClick={startAnother}
							>
								{newFormBtnLabel || t('newFormBtn')}
							</button>
						)}
						{messageType === 'error' && showTryAgainBtn && (
							<button
								type="button"
								className="fmdb-btn fmdb-btn-secondary fmdb-new-form-btn"
								onClick={showForm}
							>
								{tryAgainBtnLabel || t('tryAgainBtn')}
							</button>
						)}
					</div>
				</div>
			}
			<form
				ref={formRef}
				// An error keeps the form on screen: hiding it stranded the visitor's
				// typed data behind a message whose retry button is off by default —
				// the only way back was a reload, which lost everything. A successful
				// submission, the maintenance rejection (nothing to retry: the platform
				// is read-only) and the submit in flight hide the form.
				className={clsx("fmdb-form", classes.form,
					(isLoading || (hasMessage && messageType !== 'error')) && classes.hidden)}
				method="post"
				action={submitActionUrl}
				encType="multipart/form-data"
				id={formId}
				name={formId}
				// The accessible name of the form landmark, when the author gave the form a title: nothing
				// inside the form repeats it. Without a title there is no name — getDisplayableName() would
				// fall back to the node name, and three untitled forms would be announced "form", "form-2",
				// "form-3"; an unnamed landmark is not announced as one, which is better than a wrong name.
				aria-label={formTitle || undefined}
				// A visitor-tracking script can attach its own submit listener to any form whose name or
				// id a goal or a mapping rule watches, and send the raw DOM fields before validation. Two
				// attributes keep it off, one per code path, and they live in different files: the
				// initial scan is the Unomi tracker's, bundled into wem.min.js, and it skips a form
				// carrying data-form-id (the Jahia Forms convention); the observer of late forms is
				// wem.js, and it skips a form whose dataset.wemObserved is set. Submissions reach a
				// visitor profile through an extension module only, with the values the pipeline
				// accepted. Asserted by the Cypress spec of the form's attributes.
				data-form-id={formId}
				data-wem-observed="true"
				// Read back from the DOM by the visibility pass: the rules describe the
				// visitor experience, so they must not run while the form is authored.
				data-fmdb-edit-mode={isEditMode ? "true" : undefined}
				// Read by oneAtATime.css: the screens not on display are hidden, and every one until the island is ready.
				data-fmdb-experience={isOneAtATime ? "oneAtATime" : undefined}
				// The form is read before anything awaits: React nulls the synthetic event's currentTarget
				// once the handler returns.
				onSubmit={e => {
					const form = e.currentTarget;
					void handleSubmit(e, () => validateForm(form));
				}}
			>
				{intro && (
					<header className="fmdb-form-intro" dangerouslySetInnerHTML={{__html: introHtml}}/>
				)}

				{isMultiStep && showStepsNav && (
					<nav className={clsx("fmdb-steps-nav", classes.stepsNav)} aria-label={t('stepsNav')}>
						{visibleStepIndices.map((stepIdx, visibleIdx) => (
							<span
								key={stepIds![stepIdx]}
								className={clsx(
									"fmdb-step-indicator",
									classes.stepIndicator,
									stepIdx === currentStep && classes.stepIndicatorActive,
									visibleStepIndices.indexOf(currentStep) > visibleIdx && classes.stepIndicatorDone
								)}
								aria-current={stepIdx === currentStep ? 'step' : undefined}
							>
								<span className={clsx("fmdb-step-number", classes.stepNumber)}>{visibleIdx + 1}</span>
								<span className="fmdb-step-label">{stepLabels![stepIdx]}</span>
							</span>
						))}
					</nav>
				)}

			{children}

			{showCaptcha && (
				<Captcha
					ref={captchaRef}
					siteKey={captcha!.siteKey}
					widgetVar={captcha!.widgetVar}
					widgetTimeoutSeconds={captcha!.widgetTimeoutSeconds}
					onVerify={() => setIsCaptchaValid(true)}
					onExpire={() => setIsCaptchaValid(false)}
				/>
			)}

			{isOneAtATime && (
				// Said before it happens (WCAG 3.2.2); the fields that move on with a pick point at it.
				<span id={advanceHintId} hidden>{t('advanceHint')}</span>
			)}

			<div className="fmdb-form-actions">
					{isPaged ? (
						<>
							{!pages.isFirst && (
								<button
									type="button"
									className="fmdb-btn fmdb-btn-secondary fmdb-prev-btn"
									onClick={pages.previous}
									disabled={isLoading}
								>
									{previousBtnLabel || t('previousBtn')}
								</button>
							)}
						{!pages.isLast && (
							<button
								type="button"
								className="fmdb-btn fmdb-btn-primary fmdb-next-btn"
								onClick={() => void pages.next()}
								disabled={isNextBlocked}
							>
								{nextBtnLabel || t('nextBtn')}
							</button>
						)}
						{pages.isLast && (
							<>
								<button
									type="submit"
									className="fmdb-btn fmdb-btn-primary"
									disabled={isSubmitBlocked}
									title={submitBlockedTitle}
								>
									{submitBtnLabel || t('submitBtn')}
								</button>
								{resetButton}
							</>
						)}
						</>
					) : (
						<>
							<button type="submit" className="fmdb-btn fmdb-btn-primary" disabled={isSubmitBlocked} title={submitBlockedTitle}>
							{submitBtnLabel || t('submitBtn')}
						</button>
							{resetButton}
						</>
					)}
				</div>
			</form>

		</>

	);
}
