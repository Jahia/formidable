package org.jahia.modules.formidable.quarantine.run;

import org.jahia.modules.formidable.quarantine.chain.ChainCheck;
import org.jahia.modules.formidable.quarantine.chain.CheckTrace;
import org.jahia.modules.formidable.quarantine.chain.OutcomeKey;
import org.jahia.modules.formidable.quarantine.chain.RecordedOutcome;
import org.jahia.modules.formidable.quarantine.store.HeldRecord;
import org.jahia.modules.formidable.quarantine.store.HeldStates;
import org.jahia.modules.formidable.quarantine.store.OutcomeRecord;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The {@link CheckTrace} of every item of a held submission, from the outcomes the store recorded. Each item gets a
 * file as the run builds one, with its bytes closed, whether its bytes are present or not: a qualifier that opens a
 * file in {@code appliesTo} gets an {@link java.io.IOException}.
 */
final class CheckTraces {

    private CheckTraces() {
    }

    /**
     * @param checks the checks of the list, in its order
     * @return the trace of each item, by its name, in the order of the submission
     */
    static Map<String, List<CheckTrace.Traced>> of(HeldRecord held, List<OutcomeRecord> outcomes,
                                                   List<ChainCheck> checks) {
        boolean decided = !HeldStates.HELD.equals(held.state()) && !HeldStates.CHECKING.equals(held.state());
        ItemAccess closed = new ItemAccess();
        List<ItemFile> files = held.items().stream().map(item -> new ItemFile(held.path(), item, closed)).toList();
        Map<OutcomeKey, RecordedOutcome> recorded = OutcomeCodec.recorded(outcomes, files, checks);
        Map<String, List<CheckTrace.Traced>> traces = new LinkedHashMap<>();
        for (ItemFile file : files) {
            traces.put(file.itemName(), CheckTrace.of(checks, file, recorded, decided));
        }
        return traces;
    }
}
