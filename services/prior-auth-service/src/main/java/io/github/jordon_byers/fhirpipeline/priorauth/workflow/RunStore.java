package io.github.jordon_byers.fhirpipeline.priorauth.workflow;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Prior-auth runs, in memory. Fine for one local instance; a Cloud Run
 * deployment needs runs in PostgreSQL because instances scale to zero
 * (ARCHITECTURE.md §4.2). Kept behind this class so that swap touches
 * nothing else.
 */
@Component
public class RunStore {

    private final Map<UUID, PaRun> runs = new ConcurrentHashMap<>();

    void save(PaRun run) {
        runs.put(run.id(), run);
    }

    public Optional<PaRun> find(UUID id) {
        return Optional.ofNullable(runs.get(id));
    }

    public List<PaRun> recent(int limit) {
        return recent(limit, null);
    }

    /** Newest first; only that patient's runs when {@code patientId} is non-null. */
    public List<PaRun> recent(int limit, String patientId) {
        return runs.values().stream()
                .filter(run -> patientId == null || run.patientId().equals(patientId))
                .sorted(Comparator.comparing(PaRun::createdAt).reversed())
                .limit(limit)
                .toList();
    }
}
