package org.jahia.modules.formidable.engine.actions.common;

import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.decorator.JCRSiteNode;
import org.jahia.services.content.nodetypes.ExtendedNodeType;
import org.jahia.services.content.nodetypes.Name;
import org.jahia.services.content.nodetypes.NodeTypeRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.jcr.nodetype.NodeType;
import javax.jcr.nodetype.NodeTypeIterator;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The component permission of the chooser: a type under a mixin declared under {@code jmix:accessControllableContent}
 * is offered only when the user holds {@code component-<mixin>} on the site node. The types are doubles placed in the
 * registry of the platform under a module of the test, and removed after each test.
 */
class OfferedTypesTest {

    private static final String MODULE = "formidable-offered-types-test";
    private static final String ACCESS_CONTROLLABLE = "jmix:accessControllableContent";
    private static final String OFFERED = "testmix:offered";
    private static final String PERMISSION = "component-testmix_controlled";
    private static final String LAST_PERMISSION = "component-testmix_controlledToo";
    private static final String NO_PERMISSION = "none";

    private final List<Name> registered = new ArrayList<>();

    @BeforeEach
    void registerTypes() throws Exception {
        ExtendedNodeType offered = type(OFFERED, true);
        ExtendedNodeType controlled = type("testmix:controlled", true);
        ExtendedNodeType controlledToo = type("testmix:controlledToo", true);
        ExtendedNodeType accessControllable = type(ACCESS_CONTROLLABLE, true);
        // the platform's order of the controlled mixins: the last one found decides
        when(accessControllable.getDeclaredSubtypes()).thenAnswer(invocation -> iterator(List.of(controlled, controlledToo)));
        type("test:plain", false, offered);
        type("test:guarded", false, offered, controlled);
        type("test:controlledOnly", false, controlled);
        type("test:doubleGuarded", false, offered, controlled, controlledToo);
        ExtendedNodeType abstractOne = type("test:abstractOne", false, offered, controlled);
        when(abstractOne.isAbstract()).thenReturn(true);
    }

    @AfterEach
    void unregisterTypes() {
        registered.forEach(NodeTypeRegistry.getInstance()::unregisterNodeType);
    }

    @Test
    void aTypeUnderAControlledMixinIsOfferedOnlyWithTheComponentPermissionOnTheSite() throws Exception {
        assertEquals(List.of("test:guarded", "test:plain"), OfferedTypes.under(nodeOfSite(PERMISSION), OFFERED));
        assertEquals(List.of("test:plain"), OfferedTypes.under(nodeOfSite(NO_PERMISSION), OFFERED));
    }

    @Test
    void underTwoControlledMixinsThePermissionOfTheLastOneDecides() throws Exception {
        assertEquals(List.of("test:doubleGuarded", "test:plain"), OfferedTypes.under(nodeOfSite(LAST_PERMISSION), OFFERED));
        assertEquals(List.of("test:guarded", "test:plain"), OfferedTypes.under(nodeOfSite(PERMISSION), OFFERED));
    }

    @Test
    void aNodeOutsideASiteGetsNoType() throws Exception {
        JCRNodeWrapper node = mock(JCRNodeWrapper.class);

        assertEquals(List.of(), OfferedTypes.under(node, OFFERED));
    }

    @Test
    void theComponentPermissionIsReadOnTheSiteNodeAndNotOnTheNodeAsked() throws Exception {
        JCRNodeWrapper node = nodeOfSite(NO_PERMISSION);
        when(node.hasPermission(PERMISSION)).thenReturn(true);

        assertEquals(List.of("test:plain"), OfferedTypes.under(node, OFFERED));
    }

    /** A double of a type of the test module, of its own name and of each of its supertypes, placed in the registry. */
    private ExtendedNodeType type(String name, boolean mixin, ExtendedNodeType... supertypes) throws Exception {
        ExtendedNodeType type = mock(ExtendedNodeType.class);
        when(type.getName()).thenReturn(name);
        when(type.getSystemId()).thenReturn(MODULE);
        when(type.isMixin()).thenReturn(mixin);
        when(type.getSupertypes()).thenReturn(supertypes);
        // what the registry reads when it removes the type
        when(type.getDeclaredSupertypes()).thenReturn(supertypes);
        when(type.getMixinExtends()).thenReturn(List.of());
        when(type.isNodeType(name)).thenReturn(true);
        for (ExtendedNodeType supertype : supertypes) {
            String supertypeName = supertype.getName();
            when(type.isNodeType(supertypeName)).thenReturn(true);
        }
        NodeTypeRegistry registry = NodeTypeRegistry.getInstance();
        Name key = new Name(name, registry.getNamespaces());
        registry.addNodeType(key, type);
        registered.add(key);
        return type;
    }

    private static NodeTypeIterator iterator(List<ExtendedNodeType> types) {
        Iterator<ExtendedNodeType> each = types.iterator();
        NodeTypeIterator iterator = mock(NodeTypeIterator.class);
        when(iterator.hasNext()).thenAnswer(invocation -> each.hasNext());
        when(iterator.nextNodeType()).thenAnswer(invocation -> (NodeType) each.next());
        return iterator;
    }

    /** A node of a site where the user holds the one permission named. */
    private static JCRNodeWrapper nodeOfSite(String heldPermission) throws Exception {
        JCRSiteNode site = mock(JCRSiteNode.class);
        when(site.getInstalledModulesWithAllDependencies()).thenReturn(Set.of(MODULE));
        when(site.hasPermission(heldPermission)).thenReturn(true);
        JCRNodeWrapper node = mock(JCRNodeWrapper.class);
        when(node.getResolveSite()).thenReturn(site);
        return node;
    }
}
