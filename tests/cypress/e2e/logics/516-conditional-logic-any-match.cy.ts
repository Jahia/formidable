import {deleteNodeProperty, getNodeByPath, publishAndWaitJobEnding} from '@jahia/cypress';
import gql from 'graphql-tag';
import {CONTENT_PATH} from '../../support/constants';
import {createFormNode, createPublishedLiveFormPage, getInputTextNode, getRadioNode, getSelectNode, getStepNode} from '../../support/fixtures';
import {visitLiveForm} from '../../support/fixtures/forms';
import {expectErrorResponse, expectSuccessResponse, postDirectMultipartSubmission, withSameOriginHeaders} from '../security/support';
import {useFormidableSite} from '../support/useFormidableSite';

const AMOUNT_FROM_3M_RULE = JSON.stringify({
	logicId: 'any-amount',
	sourceFieldName: 'amount',
	sourceFieldType: 'fmdb:select',
	valueKind: 'choice',
	operator: 'in',
	values: ['3-5m', '5-10m', 'over-10m']
});

const CHANGE_EXPECTED_RULE = JSON.stringify({
	logicId: 'any-change',
	sourceFieldName: 'change',
	sourceFieldType: 'fmdb:radio',
	valueKind: 'choice',
	operator: 'in',
	values: ['yes-sale', 'yes-job', 'yes-property', 'yes-inheritance', 'yes-maturity']
});

const INVESTMENT_AMOUNT = getSelectNode({
	name: 'amount',
	title: 'Investment amount',
	required: true,
	options: [
		{value: 'under-3m', label: 'Under 3M'},
		{value: '3-5m', label: '3 to 5M'},
		{value: '5-10m', label: '5 to 10M'},
		{value: 'over-10m', label: 'Over 10M'}
	]
});

const CHANGE_OF_SITUATION = getRadioNode({
	name: 'change',
	title: 'Change of situation in the next two years',
	required: true,
	choices: [
		{value: 'yes-sale', label: 'Yes, sale of a business'},
		{value: 'yes-job', label: 'Yes, job change'},
		{value: 'yes-property', label: 'Yes, property'},
		{value: 'yes-inheritance', label: 'Yes, inheritance'},
		{value: 'yes-maturity', label: 'Yes, product maturity'},
		{value: 'no', label: 'No'},
		{value: 'other', label: 'Other'}
	]
});

const liveStepPropertyNames = (stepPath: string) =>
	getNodeByPath(stepPath, ['logicsMatch'], undefined, [], 'LIVE').then(response =>
		(response?.data?.jcr?.nodeByPath?.properties ?? []).map((property: {name: string}) => property.name));

const twoStepForm = (suffix: string, match: 'any' | 'absent') => {
	const detailsStep = getStepNode({
		name: 'detailsStep',
		title: 'Details step',
		label: 'Details step',
		children: [getInputTextNode({name: 'details', title: 'Details'})]
	});
	detailsStep.properties = [
		...(detailsStep.properties ?? []),
		{name: 'logics', values: [AMOUNT_FROM_3M_RULE, CHANGE_EXPECTED_RULE]},
		...(match === 'any' ? [{name: 'logicsMatch', value: 'any'}] : [])
	];

	return createPublishedLiveFormPage(`any-match-${suffix}-${Date.now()}`, `Any match ${suffix}`, [
		getStepNode({
			name: 'profileStep',
			title: 'Profile step',
			label: 'Profile step',
			children: [INVESTMENT_AMOUNT, CHANGE_OF_SITUATION]
		}),
		detailsStep
	]).then(info => {
		if (match === 'absent') {
			const stepPath = `${info.formPath}/fields/detailsStep`;
			// The CND autocreates logicsMatch: deleting it gives a step saved before the mode existed.
			deleteNodeProperty(stepPath, 'logicsMatch', undefined);
			publishAndWaitJobEnding(info.formPath);
			liveStepPropertyNames(stepPath).should('not.include', 'logicsMatch');
		}

		return cy.wrap(info, {log: false});
	});
};

const detailsStepWrapper = () => cy.get('[data-fmdb-node-name="detailsStep"]');

const EDIT_FORM_FIELDS = gql`
	query logicSectionFields($path: String!, $uiLocale: String!) {
		forms {
			editForm(uiLocale: $uiLocale, locale: "en", uuidOrPath: $path) {
				sections {
					name
					fieldSets {
						name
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
	data?: {forms?: {editForm?: {sections: Array<{name: string; fieldSets: Array<{name: string; fields: EditorField[]}>}>}}};
}

const logicSectionFieldSets = (path: string, uiLocale: string) =>
	cy.apollo({query: EDIT_FORM_FIELDS, variables: {path, uiLocale}}).then((response: EditFormResponse) => {
		expect(response.errors, `GraphQL errors for the edit dialog of ${path}`).to.be.undefined;
		const section = response.data?.forms?.editForm?.sections.find(candidate => candidate.name === 'logic');
		expect(section, 'the Conditional display section').to.exist;
		return cy.wrap(section!.fieldSets);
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
			it(`offers the choice above the rules, in their fieldset, "all" by default (${uiLocale})`, () => {
				logicSectionFieldSets(`${CONTENT_PATH}/${FORM_NAME}/fields/firstStep`, uiLocale).then(fieldSets => {
					expect(fieldSets.map(fieldSet => fieldSet.name), 'the fieldsets of Conditional display').to.deep.equal(['rules']);
					const [{fields}] = fieldSets;
					expect(fields.map(field => field.name), 'the fields of the rules fieldset').to.deep.equal(['logicsMatch', 'logics']);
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
				let form = visitLiveForm(livePath);
				form.getSelectInput('amount').select('Over 10M');
				form.getRadioGroup('change').select('No');
				detailsStepWrapper().should('have.attr', 'data-fmdb-logics-match', 'any');
				form.nextStep();
				form.getTextInput('details').shouldBeVisible().type('portfolio');
				form.submit();
				form.getSuccessMessage().should('be.visible');

				form = visitLiveForm(livePath);
				form.getSelectInput('amount').select('Under 3M');
				form.getRadioGroup('change').select('Yes, inheritance');
				detailsStepWrapper().should('have.attr', 'data-fmdb-logic-hidden', 'false');

				form.getRadioGroup('change').select('No');
				detailsStepWrapper().should('have.attr', 'data-fmdb-logic-hidden', 'true');
				form.getTextInput('details').shouldBeDisabled();
				form.submit();
				form.getSuccessMessage().should('be.visible');
			});
		});

		it('keeps the step hidden until every rule matches when the element has no mode', () => {
			twoStepForm('page-all', 'absent').then(({livePath}) => {
				const form = visitLiveForm(livePath);
				form.getSelectInput('amount').select('Over 10M');
				form.getRadioGroup('change').select('No');
				detailsStepWrapper().should('not.have.attr', 'data-fmdb-logics-match');
				detailsStepWrapper().should('have.attr', 'data-fmdb-logic-hidden', 'true');

				form.getRadioGroup('change').select('Yes, inheritance');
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
					fields: {amount: 'over-10m', change: 'no', details: 'portfolio'},
					headers: withSameOriginHeaders()
				}).then(expectSuccessResponse);
				postDirectMultipartSubmission({
					formId,
					fields: {amount: 'under-3m', change: 'yes-inheritance', details: 'portfolio'},
					headers: withSameOriginHeaders()
				}).then(expectSuccessResponse);
				postDirectMultipartSubmission({
					formId,
					fields: {amount: 'under-3m', change: 'no', details: 'smuggled'},
					headers: withSameOriginHeaders()
				}).then(response => expectErrorResponse(response, 400, 'FMDB-013'));
			});
		});

		it('still requires every rule for an element without a mode', () => {
			twoStepForm('server-all', 'absent').then(({formId}) => {
				cy.logout();
				postDirectMultipartSubmission({
					formId,
					fields: {amount: 'over-10m', change: 'no', details: 'smuggled'},
					headers: withSameOriginHeaders()
				}).then(response => expectErrorResponse(response, 400, 'FMDB-013'));
			});
		});
	});
});
