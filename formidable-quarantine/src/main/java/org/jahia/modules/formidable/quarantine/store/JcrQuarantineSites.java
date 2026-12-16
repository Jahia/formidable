package org.jahia.modules.formidable.quarantine.store;

import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeIteratorWrapper;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.RepositoryException;
import javax.jcr.ValueFactory;
import javax.jcr.query.Query;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** The {@link QuarantineSites} of the module, read with a system session. */
@Component(service = QuarantineSites.class, immediate = true)
public class JcrQuarantineSites implements QuarantineSites {

    /** The mixin of the site settings of the quarantine. */
    public static final String SITE_MIXIN = "fmdbqmix:quarantineSite";
    static final String RETENTION_DAYS = "retentionDays";
    private static final String SITES = "/sites";
    private static final String DEFAULT_WORKSPACE = "default";
    private static final Logger log = LoggerFactory.getLogger(JcrQuarantineSites.class);
    /** The site keys refused once: the scheduled run warns once for each, and not at each call. */
    private final Set<String> refusedKeys = ConcurrentHashMap.newKeySet();

    /** Runs the callback in a system session of the workspace. A unit test overrides it with a mocked session. */
    <T> T inSystemSession(String workspace, JCRCallback<T> callback) throws RepositoryException {
        return JCRTemplate.getInstance().doExecuteWithSystemSessionAsUser(null, workspace, null, callback);
    }

    @Override
    public List<String> withTree() throws QuarantineStoreException {
        try {
            return inSystemSession(JcrQuarantineStore.LIVE_WORKSPACE, session -> {
                List<String> keys = new ArrayList<>();
                if (!session.nodeExists(SITES)) {
                    return keys;
                }
                JCRNodeIteratorWrapper sites = session.getNode(SITES).getNodes();
                for (JCRNodeWrapper site : sites) {
                    if (site.hasNode(QuarantineTree.ROOT_NAME)
                            && site.getNode(QuarantineTree.ROOT_NAME).isNodeType(QuarantineTree.ROOT_TYPE)) {
                        keys.add(site.getName());
                    }
                }
                return keys;
            });
        } catch (RepositoryException e) {
            throw new QuarantineStoreException("The sites of the quarantine cannot be read", e);
        }
    }

    /**
     * Runs the queries of the due submissions of the pass ({@link JcrHeldQueries#dueQueries}) for one row at most. A
     * site key that the queries refuse has no due submission: a warning names it once.
     */
    @Override
    public boolean anyDue(String siteKey, Instant now) throws QuarantineStoreException {
        if (!HeldIds.isSiteKey(siteKey)) {
            if (refusedKeys.add(siteKey)) {
                log.warn("Site {}: its key is not one that the quarantine queries, its held submissions are not run",
                        siteKey);
            }
            return false;
        }
        try {
            return inSystemSession(JcrQuarantineStore.LIVE_WORKSPACE, session -> {
                if (!session.nodeExists(QuarantineTree.rootPath(siteKey))) {
                    return false;
                }
                for (JcrHeldQueries.DueQuery due : JcrHeldQueries.dueQueries(siteKey, null, false)) {
                    if (found(session, due, now)) {
                        return true;
                    }
                }
                return false;
            });
        } catch (RepositoryException e) {
            throw new QuarantineStoreException("The due submissions of site " + siteKey + " cannot be read", e);
        }
    }

    /** Runs the query for one row at most. */
    private boolean found(JCRSessionWrapper session, JcrHeldQueries.DueQuery due, Instant now)
            throws RepositoryException {
        Query query = createQuery(session, due.statement());
        ValueFactory values = session.getValueFactory();
        for (Map.Entry<String, String> value : due.values().entrySet()) {
            query.bindValue(value.getKey(), values.createValue(value.getValue()));
        }
        if (due.bindsNow()) {
            query.bindValue(JcrHeldQueries.NOW_VARIABLE, values.createValue(JcrHeldQueries.utc(now)));
        }
        query.setLimit(1);
        return query.execute().getNodes().hasNext();
    }

    /** Creates a JCR-SQL2 query of the session. A unit test overrides it with a mocked query. */
    Query createQuery(JCRSessionWrapper session, String statement) throws RepositoryException {
        return session.getWorkspace().getQueryManager().createQuery(statement, Query.JCR_SQL2);
    }

    @Override
    public OptionalLong retentionDays(String siteKey) throws QuarantineStoreException {
        try {
            return inSystemSession(DEFAULT_WORKSPACE, session -> {
                String path = QuarantineTree.sitePath(siteKey);
                if (!session.nodeExists(path)) {
                    return OptionalLong.empty();
                }
                JCRNodeWrapper site = session.getNode(path);
                if (!site.isNodeType(SITE_MIXIN) || !site.hasProperty(RETENTION_DAYS)) {
                    return OptionalLong.empty();
                }
                return OptionalLong.of(site.getProperty(RETENTION_DAYS).getLong());
            });
        } catch (RepositoryException e) {
            throw new QuarantineStoreException("The retention of site " + siteKey + " cannot be read", e);
        }
    }
}
