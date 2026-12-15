import {ConditionalLogicEditor} from '../../page-object';
import {
	createFormContentConditionalLogicForm,
	getConditionalLogicNode,
	getRichTextNode,
	getSelectNode,
	parseStoredLogicRule
} from '../../support/fixtures';
import {createPublishedLiveFormPage, visitLiveForm} from '../../support/fixtures/forms';
import {useFormidableSite} from '../support/useFormidableSite';

/**
 * Content that is not a field (fmdbmix:formContent, the rich text) carries conditional display
 * rules like a field: fmdbmix:formContent extends fmdbmix:formLogicElement. It is a target only,
 * never a source, because it is no fmdbmix:formElement nor fmdbmix:formStep.
 */
describe('Form logic - 516 Conditional display of form content', () => {
	useFormidableSite();

	it('offers the fields before a rich text as sources, and stores its rule', () => {
		createFormContentConditionalLogicForm(`${Date.now()}-editor`).then(({rolePath, targetPath}) => {
			// The rich text editor fills the Content section and pushes the rules below the
			// viewport, where the menu of a rule opens out of sight: fold it first.
			const editor = ConditionalLogicEditor.visit(targetPath).closeSection('content');
			const logicField = editor.logicField;

			logicField.addRule();
			logicField.openSourceDropdown(0);
			// 'intro' is a rich text before the target, so form content and no source. 'nickname' stands after it.
			logicField.menuShouldHaveItems(['role']);
			logicField.menuShouldNotHaveItems(['intro', 'admin-help', 'nickname']);
			logicField.selectMenuItem('role');
			logicField.selectValue(0, 'admin');
			editor.save();

			cy.waitUntil(() => getConditionalLogicNode(targetPath).then(node => {
				const logicChildren = node.descendant?.children?.nodes ?? [];
				return logicChildren.length === 1 && Boolean(logicChildren[0].property?.refNode?.uuid);
			}));

			getConditionalLogicNode(targetPath).then(node => {
				const rawLogics = node.properties?.find(property => property.name === 'logics')?.values ?? [];
				expect(rawLogics).to.have.length(1);

				const storedRule = parseStoredLogicRule(rawLogics[0]);
				expect(storedRule.sourceFieldName).to.equal('role');
				expect(storedRule.operator).to.equal('in');
				expect(storedRule.values).to.deep.equal(['admin']);

				const logicChild = node.descendant?.children?.nodes?.[0];
				expect(logicChild?.property?.refNode?.path).to.equal(rolePath);
			});
		});
	});

	it('shows a rich text only while its rule matches in the live form', () => {
		const adminRule = JSON.stringify({
			logicId: 'rt-content',
			sourceFieldName: 'role',
			sourceFieldType: 'fmdb:select',
			valueKind: 'choice',
			operator: 'in',
			values: ['admin']
		});
		const adminHelp = getRichTextNode({name: 'admin-help', text: '<p>admin-help</p>'});
		adminHelp.properties = [...adminHelp.properties, {name: 'logics', values: [adminRule]}];

		createPublishedLiveFormPage(`content-live-${Date.now()}`, 'Form content live form', [
			// The select has no empty option, so the browser selects the first one on load:
			// 'admin' comes first. The server renders every rule target hidden, so the rich text
			// shows on load only once the browser has evaluated its rule.
			getSelectNode({
				name: 'role',
				title: 'role',
				options: [
					{value: 'admin', label: 'admin', selected: false},
					{value: 'editor', label: 'editor', selected: false}
				]
			}),
			getRichTextNode({name: 'intro', text: '<p>intro</p>'}),
			adminHelp
		]).then(({livePath}) => {
			const form = visitLiveForm(livePath);
			const wrapperOf = (name: string) => form.get().find(`[data-fmdb-node-name="${name}"]`);

			wrapperOf('admin-help')
				.should('have.attr', 'data-fmdb-logic-hidden', 'false')
				.and('have.class', 'fmdb-logic-target')
				.and('be.visible')
				.and('contain', 'admin-help');
			// A rich text without a rule is untouched.
			wrapperOf('intro').should('be.visible');
			wrapperOf('intro').should('not.have.class', 'fmdb-logic-target');

			form.getSelectInput('role').select('editor');
			wrapperOf('admin-help').should('have.attr', 'data-fmdb-logic-hidden', 'true');
			wrapperOf('admin-help').should('not.be.visible');

			form.getSelectInput('role').select('admin');
			wrapperOf('admin-help').should('have.attr', 'data-fmdb-logic-hidden', 'false');
			wrapperOf('admin-help').should('be.visible');
		});
	});
});
