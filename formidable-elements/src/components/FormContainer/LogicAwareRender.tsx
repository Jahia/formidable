import {getNodeProps, Render, server, useServerContext} from "@jahia/javascript-modules-library";
import clsx from "clsx";
import {type ConditionalLogicRule, parseConditionalLogicRules} from "~/utils/conditionalLogic";
import {
	type FieldActionNodeLike,
	type FieldActionsOfNode,
	fieldActionsOf,
	sensitiveValueConsumersOf,
} from "~/utils/fieldActions.server";
import {SENSITIVE_FIELD_MIXIN} from "~/utils/sensitiveFields";

type LogicAwareRenderNode = Parameters<typeof getNodeProps>[0];

export interface LogicAwareRenderProps {
	node: LogicAwareRenderNode;
	view?: string;
	parameters?: Record<string, string>;
	className?: string;
	/** Keeps logic-driven elements visible outside edit mode (the cm inspection view). */
	showLogicHidden?: boolean;
}

/**
 * Enriches rendered rules with source node UUIDs from logicsSrc weakreferences.
 * Each logicId in the parsed rules maps to a child node under logicsSrc
 * whose logicNodeSource property points to the actual source field.
 * Mutates rules in place to add or refresh sourceNodeId for runtime evaluation.
 * A rule sourced on a sensitive field is not bound: the engine holds it a broken source and hides
 * its target, and the client fails it closed on the source wrapper's data-fmdb-sensitive marker.
 */
const resolveSourceNodeIds = (node: LogicAwareRenderNode, logics: ConditionalLogicRule[]) => {
	try {
		if (!node.hasNode("logicsSrc")) return;
		const logicsSrcNode = node.getNode("logicsSrc");
		for (const rule of logics) {
			if (!rule.logicId) continue;
			try {
				if (!logicsSrcNode.hasNode(rule.logicId)) continue;
				const srcChild = logicsSrcNode.getNode(rule.logicId);
				const sourceNode = srcChild.getProperty("logicNodeSource").getNode();
				if (sourceNode.isNodeType(SENSITIVE_FIELD_MIXIN)) continue;
				rule.sourceNodeId = sourceNode.getIdentifier();
			} catch (e) {
				console.error(`[LogicAwareRender] Broken weakref for logicId '${rule.logicId}' on node '${node.getPath()}':`, e);
			}
		}
	} catch (e) {
		console.error(`[LogicAwareRender] Failed to access logicsSrc on node '${node.getPath()}':`, e);
	}
};

/**
 * The field's actions, read for the marker and the zone; an unreadable node is a field without
 * actions here — the pipeline, which walks the form itself, still judges the submission.
 * On a sensitive field, the engine says which field actions consume its value; the others never make
 * the browser ask. The engine's service is looked up once per field, and only for a sensitive one.
 */
const resolveFieldActions = (node: LogicAwareRenderNode): FieldActionsOfNode => {
	try {
		return fieldActionsOf(node as unknown as FieldActionNodeLike, sensitiveValueConsumersOf((name) => server.osgi.getService(name)));
	} catch (e) {
		console.error(`[LogicAwareRender] Failed to read the field actions of node '${node.getPath()}':`, e);
		return {hasList: false};
	}
};

/**
 * Attaches the zone's Page Builder module to the field's. jContent takes a module's parent from its
 * `data-jahia-parent` attribute when it carries one, and from the closest module up the DOM otherwise;
 * the engine emits no such attribute, and the zone's module sits next to the field's inside this wrapper,
 * so the closest module is the fields container's — jContent would count the zone among the fields:
 * insertion points around it, and a zone that drags among them. The module ids are drawn at render
 * time, so the attribute cannot be written server-side: this script, run as the page is parsed and
 * before jContent reads the boxes, stamps the field's module id on the zone's and removes itself.
 * Edit mode only, like the zone (docs/architecture/field-actions.md, "The zone").
 */
const ATTACH_ZONE_TO_FIELD_SCRIPT = "(function(s){var z=s.previousElementSibling,f=z&&z.previousElementSibling;"
	+ "if(z&&f&&z.getAttribute('jahiatype')==='module'&&f.getAttribute('jahiatype')==='module'){z.setAttribute('data-jahia-parent',f.id);}"
	+ "s.parentNode.removeChild(s);})(document.currentScript);";

const LogicAwareRender = ({node, view, parameters, className, showLogicHidden}: LogicAwareRenderProps) => {
	const {renderContext} = useServerContext();
	const {logics: rawLogics, logicsMatch} = getNodeProps<{logics?: string[]; logicsMatch?: string}>(node, ["logics", "logicsMatch"]);
	const logics = node.isNodeType("fmdbmix:formLogicElement")
		? parseConditionalLogicRules(rawLogics ?? [])
		: [];

	const hasLogic = logics.length > 0;

	if (hasLogic) {
		resolveSourceNodeIds(node, logics);
	}

	// In Page Builder, logic-hidden elements must stay visible to remain editable; the cm
	// inspection view keeps them visible too (no script there would ever reveal them).
	const hideForLogic = hasLogic && !renderContext.isEditMode() && !showLogicHidden;

	// Field actions (docs/architecture/field-actions.md): the marker tells the client when to ask
	// the engine about this field, the zone shows the contributor what checks it. Both live on
	// this wrapper rather than in the field views, so a field from any module gets them without
	// calling anything — fields only ever render inside a Formidable container.
	const fieldActions = resolveFieldActions(node);
	const isEditMode = renderContext.isEditMode();

	return (
		<div
			// Stable, server-rendered hook: the element is driven by conditional logic,
			// whatever its current visibility (that state lives in data-fmdb-logic-hidden).
			className={clsx(className, hasLogic && "fmdb-logic-target")}
			style={hideForLogic ? {display: "none"} : undefined}
			aria-hidden={hideForLogic ? "true" : undefined}
			data-fmdb-logic-hidden={hideForLogic ? "true" : undefined}
			data-fmdb-node-id={node.getIdentifier()}
			data-fmdb-node-name={node.getName()}
			data-fmdb-node-type={node.getPrimaryNodeTypeName()}
			// Content (rich text) is shown with the field after it in One-at-a-time: the mixin is only readable here.
			data-fmdb-content={node.isNodeType("fmdbmix:formContent") ? "true" : undefined}
			// A secret, whatever its control's type (a PIN in a text input, a show/hide toggle): the client
			// never prints it in a message, empties it after a refusal, and never evaluates a rule on it.
			data-fmdb-sensitive={node.isNodeType(SENSITIVE_FIELD_MIXIN) ? "true" : undefined}
			data-fmdb-logics={hasLogic ? JSON.stringify(logics) : undefined}
			// Written only for "any": an element without it combines its rules with AND, as before the mode existed.
			data-fmdb-logics-match={hasLogic && logicsMatch === "any" ? "any" : undefined}
			// Rendered on every surface (harmless: the client hook is off in edit mode), absent when
			// nothing checks the field, so the client never asks about a field with no action.
			data-fmdb-field-action={fieldActions.trigger}
		>
			{view
				? <Render node={node} view={view} parameters={parameters}/>
				: <Render node={node} parameters={parameters}/>}
			{/* The checks of this field, as a zone under it while authoring — inside the wrapper so
			    it moves with the field's Page Builder box, and attached to the field's module by the
			    script (above) so jContent never counts it among the fields. Rendered as soon as the
			    switch is on, empty list included (that is where the create button lives); the views
			    also answer nothing outside edit mode, so nothing of it reaches live or preview. */}
			{isEditMode && fieldActions.hasList && (
				<>
					<Render node={node.getNode("actions")} view="hidden.authoring"/>
					<script dangerouslySetInnerHTML={{__html: ATTACH_ZONE_TO_FIELD_SCRIPT}}/>
				</>
			)}
		</div>
	);
};

LogicAwareRender.displayName = "LogicAwareRender";

export default LogicAwareRender;
