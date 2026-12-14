import {CONDITIONAL_LOGIC_FORM_ELEMENTS, getInputTextNode, getRichTextNode} from '../../support/fixtures';
import {createPublishedLiveFormPage, visitEditForm, visitPreviewForm} from '../../support/fixtures/forms';
import {useFormidableSite} from '../support/useFormidableSite';

/**
 * Visibility rules describe the visitor experience, so they must not run in edit mode:
 * a field the rule hides would be invisible to the contributor, who could then neither
 * select nor configure it. Edit mode renders the whole form structure unconditionally;
 * live and preview keep hiding what the rules hide.
 */
describe('Form logic - 511 Rules never hide a field in edit mode', () => {
	useFormidableSite();

	const gatedRule = JSON.stringify({
		logicId: 'rt-edit-mode',
		sourceFieldName: 'role',
		sourceFieldType: 'fmdb:select',
		valueKind: 'choice',
		operator: 'in',
		value: 'admin'
	});

	// Form content (a rich text) carries rules too, and stays editable in edit mode like a field.
	const gatedHelpRule = JSON.stringify({...JSON.parse(gatedRule), logicId: 'rt-edit-mode-help'});

	const wrapperOf = (fieldName: string) => cy.get(`[data-fmdb-node-name="${fieldName}"]`);

	it('renders a gated field and a gated rich text unhidden in edit mode while preview still hides them', () => {
		createPublishedLiveFormPage(
			`logic-edit-mode-${Date.now()}`,
			'Logic edit mode form',
			[
				...CONDITIONAL_LOGIC_FORM_ELEMENTS,
				{
					...getInputTextNode({name: 'gated', title: 'gated'}),
					properties: [
						{name: 'jcr:title', value: 'gated', language: 'en'},
						{name: 'logics', values: [gatedRule]}
					]
				},
				(() => {
					const help = getRichTextNode({name: 'gated-help', text: '<p>gated help</p>'});
					help.properties = [...(help.properties ?? []), {name: 'logics', values: [gatedHelpRule]}];
					return help;
				})()
			]
		).then(({pagePath, livePath}) => {
			// 'role' is left unselected, so the rule resolves to false everywhere:
			// only the rendering mode decides whether the field is hidden.
			visitEditForm(pagePath);
			// The rendering mode has to reach the island too: the hydrated form re-runs
			// the rules, so without this marker it would hide back what the server showed.
			cy.get('form.fmdb-form').should('have.attr', 'data-fmdb-edit-mode', 'true');
			// One subject per assertion: `should('not.have.attr')` yields the attribute
			// value, so chaining a second one with `.and` would assert on undefined.
			wrapperOf('gated').should('exist');
			wrapperOf('gated').should('not.have.attr', 'data-fmdb-logic-hidden');
			wrapperOf('gated').should('not.have.attr', 'aria-hidden');
			// Hiding also disables the controls it covers, so being visible is not enough:
			// the contributor must be able to type in the field.
			cy.get('input[name="gated"]').should('be.visible').and('not.be.disabled');
			// The styling hook is about the nature of the element, not its state: it is
			// there in edit mode too, and only on elements that carry rules.
			wrapperOf('gated').should('have.class', 'fmdb-logic-target');
			wrapperOf('role').should('not.have.class', 'fmdb-logic-target');
			wrapperOf('gated-help').should('not.have.attr', 'data-fmdb-logic-hidden');
			wrapperOf('gated-help').should('be.visible').and('contain', 'gated help');
			wrapperOf('gated-help').should('have.class', 'fmdb-logic-target');

			visitPreviewForm(livePath);
			wrapperOf('gated').should('have.attr', 'data-fmdb-logic-hidden', 'true');
			wrapperOf('gated').should('have.class', 'fmdb-logic-target');
			wrapperOf('gated-help').should('have.attr', 'data-fmdb-logic-hidden', 'true');
			wrapperOf('gated-help').should('not.be.visible');
		});
	});
});
