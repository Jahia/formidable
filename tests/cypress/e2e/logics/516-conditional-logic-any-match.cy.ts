import gql from 'graphql-tag';
import {CONTENT_PATH} from '../../support/constants';
import {createFormNode, createPublishedLiveFormPage, getInputTextNode, getStepNode} from '../../support/fixtures';
import {visitLiveForm} from '../../support/fixtures/forms';
import {expectErrorResponse, expectSuccessResponse, postDirectMultipartSubmission, withSameOriginHeaders} from '../security/support';
import {useFormidableSite} from '../support/useFormidableSite';

/** Shows the element when the amount is over 3 million. */
const AMOUNT_RULE = JSON.stringify({
	logicId: 'any-amount',
	sourceFieldName: 'amount',
	sourceFieldType: 'fmdb:inputText',
	valueKind: 'text',
	operator: 'equals',
	value: 'over'
});

/** Shows the element when a change of situation is expected. */
const CHANGE_RULE = JSON.stringify({
	logicId: 'any-change',
	sourceFieldName: 'change',
	sourceFieldType: 'fmdb:inputText',
	valueKind: 'text',
	operator: 'equals',
	value: 'yes'
});

/**
 * A two-step form whose second step carries both rules, combined with `match` ('all' when absent): the
 * customer case of Jahia/formidable#534, "an amount over 3 million, or a change expected".
 */
const twoStepForm = (suffix: string, match?: 'all' | 'any') => {
	const detailsStep = getStepNode({
		name: 'detailsStep',
		title: 'Details step',
		label: 'Details step',
		children: [getInputTextNode({name: 'details', title: 'Details'})]
	});
	detailsStep.properties = [
		...(detailsStep.properties ?? []),
		{name: 'logics', values: [AMOUNT_RULE, CHANGE_RULE]},
		...(match ? [{name: 'logicsMatch', value: match}] : [])
	];

	return createPublishedLiveFormPage(`any-match-${suffix}-${Date.now()}`, `Any match ${suffix}`, [
		getStepNode({
			name: 'profileStep',
			title: 'Profile step',
			label: 'Profile step',
			children: [getInputTextNode({name: 'amount', title: 'Amount'}), getInputTextNode({name: 'change', title: 'Change'})]
		}),
		detailsStep
	]);
};

const detailsStepWrapper = () => cy.get('[data-fmdb-node-name="detailsStep"]');

const EDIT_FORM_FIELDS = gql`
	query logicSectionFields($path: String!, $uiLocale: String!) {
		forms {
			editForm(uiLocale: $uiLocale, locale: "en", uuidOrPath: $path) {
				sections {
					name
					fieldSets {
						fields {
							name
							displayName
							defaultValues {
								string
							}
							valueConstraints {
								displayValue
								value {
									string
								}
							}
						}
					}
				}
			}
		}
	}
`;

interface EditorField {
	name: string;
	displayName: string;
	defaultValues?: Array<{string: string}> | null;
	valueConstraints?: Array<{displayValue: string; value: {string: string}}> | null;
}

interface EditFormResponse {
	errors?: unknown;
	data?: {forms?: {editForm?: {sections: Array<{name: string; fieldSets: Array<{fields: EditorField[]}>}>}}};
}

/** The fields of the Conditional display section (`logic`) in the edit dialog of `path`, in their order. */
const logicSectionFields = (path: string, uiLocale: string) =>
	cy.apollo({query: EDIT_FORM_FIELDS, variables: {path, uiLocale}}).then((response: EditFormResponse) => {
		expect(response.errors, `GraphQL errors for the edit dialog of ${path}`).to.be.undefined;
		const section = response.data?.forms?.editForm?.sections.find(candidate => candidate.name === 'logic');
		expect(section, 'the Conditional display section').to.exist;
		return cy.wrap(section!.fieldSets.flatMap(fieldSet => fieldSet.fields));
	});

describe('Form logic - 516 An element shown when at least one rule matches', () => {
	useFormidableSite();

	describe('the editor', () => {
		const FORM_NAME = 'any-match-dialog-form';

		before(() => {
			cy.login();
			createFormNode(FORM_NAME, 'Any match dialog form', [
				getStepNode({name: 'firstStep', title: 'First step', label: 'First step', children: [getInputTextNode({name: 'amount', title: 'Amount'})]})
			]);
			cy.logout();
		});

		[
			{uiLocale: 'en', label: 'Show this element when', all: 'all rules match', any: 'at least one rule matches'},
			{uiLocale: 'fr', label: 'Afficher cet élément quand', all: 'toutes les règles sont satisfaites', any: 'au moins une règle est satisfaite'}
		].forEach(({uiLocale, label, all, any}) => {
			it(`offers the choice above the rules, "all" by default (${uiLocale})`, () => {
				logicSectionFields(`${CONTENT_PATH}/${FORM_NAME}/fields/firstStep`, uiLocale).then(fields => {
					expect(fields.map(field => field.name), 'the fields of Conditional display').to.deep.equal(['logicsMatch', 'logics']);
					const [match] = fields;
					expect(match.displayName).to.equal(label);
					expect(match.defaultValues?.map(value => value.string)).to.deep.equal(['all']);
					expect(match.valueConstraints?.map(constraint => [constraint.value.string, constraint.displayValue])).to.deep.equal([
						['all', all],
						['any', any]
					]);
				});
			});
		});
	});

	describe('the page', () => {
		it('shows the step when one rule matches, and lets the visitor submit from step 1 when none does', () => {
			twoStepForm('page', 'any').then(({livePath}) => {
				// Over 3 million, no change: the amount rule alone shows the step.
				let form = visitLiveForm(livePath);
				form.getTextInput('amount').type('over');
				form.getTextInput('change').type('no');
				detailsStepWrapper().should('have.attr', 'data-fmdb-logics-match', 'any');
				form.nextStep();
				form.getTextInput('details').shouldBeVisible().type('portfolio');
				form.submit();
				form.getSuccessMessage().should('be.visible');

				// Under 3 million, a change expected: the change rule alone shows the step.
				form = visitLiveForm(livePath);
				form.getTextInput('amount').type('under');
				form.getTextInput('change').type('yes');
				detailsStepWrapper().should('have.attr', 'data-fmdb-logic-hidden', 'false');

				// Under 3 million, no change: no rule matches, the step hides and step 1 submits.
				form.getTextInput('change').clear().type('no');
				detailsStepWrapper().should('have.attr', 'data-fmdb-logic-hidden', 'true');
				form.getTextInput('details').shouldBeDisabled();
				form.submit();
				form.getSuccessMessage().should('be.visible');
			});
		});

		it('keeps the step hidden until every rule matches when the element has no mode', () => {
			twoStepForm('page-all').then(({livePath}) => {
				const form = visitLiveForm(livePath);
				form.getTextInput('amount').type('over');
				form.getTextInput('change').type('no');
				detailsStepWrapper().should('not.have.attr', 'data-fmdb-logics-match');
				detailsStepWrapper().should('have.attr', 'data-fmdb-logic-hidden', 'true');

				form.getTextInput('change').clear().type('yes');
				detailsStepWrapper().should('have.attr', 'data-fmdb-logic-hidden', 'false');
			});
		});
	});

	describe('the server', () => {
		it('accepts a value for the step when one rule matches, and rejects it when none does', () => {
			twoStepForm('server', 'any').then(({formId}) => {
				cy.logout();
				postDirectMultipartSubmission({
					formId,
					fields: {amount: 'over', change: 'no', details: 'portfolio'},
					headers: withSameOriginHeaders()
				}).then(expectSuccessResponse);
				postDirectMultipartSubmission({
					formId,
					fields: {amount: 'under', change: 'yes', details: 'portfolio'},
					headers: withSameOriginHeaders()
				}).then(expectSuccessResponse);
				postDirectMultipartSubmission({
					formId,
					fields: {amount: 'under', change: 'no', details: 'smuggled'},
					headers: withSameOriginHeaders()
				}).then(response => expectErrorResponse(response, 400, 'FMDB-013'));
			});
		});

		it('still requires every rule for an element without a mode', () => {
			twoStepForm('server-all').then(({formId}) => {
				cy.logout();
				postDirectMultipartSubmission({
					formId,
					fields: {amount: 'over', change: 'no', details: 'smuggled'},
					headers: withSameOriginHeaders()
				}).then(response => expectErrorResponse(response, 400, 'FMDB-013'));
			});
		});
	});
});
