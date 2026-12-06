package io.github.jordon_byers.fhirpipeline.priorauth.workflow;

import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoverageCard;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.OrderableService;
import io.github.jordon_byers.fhirpipeline.priorauth.payer.PayerDecision;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.ValidationIssue;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * One prior-auth request moving through {@link PaState}. Mutable, but every
 * state change goes through {@link #moveTo}, which enforces the graph and
 * records history. Callers hold the run's monitor ({@code synchronized (run)})
 * across a multi-step change so concurrent requests can't interleave.
 */
public final class PaRun {

    /** One edge taken through the graph, with a human-readable note. */
    public record Transition(PaState from, PaState to, Instant at, String note) {
    }

    /**
     * What the PREFILL step produced, and by whom.
     *
     * @param answers   what survived the validation gate (empty if the output was rejected)
     * @param error     set when the step threw instead of returning output
     * @param rawOutput the step's output exactly as returned, capped in size
     */
    public record Prefill(String source, AnswerSet answers, String error, String rawOutput) {
    }

    /** The outgoing PAS bundle as sent, plus non-blocking validation warnings. */
    public record Submission(String bundleJson, List<String> warnings) {
    }

    private final UUID id;
    private final String patientId;
    private final OrderableService service;
    private final Instant createdAt;
    private final List<Transition> history = new ArrayList<>();
    private PaState state = PaState.CREATED;
    private Instant updatedAt;
    private CoverageCard coverage;
    private Prefill prefill;
    private List<ValidationIssue> issues = List.of();
    private AnswerSet submittedAnswers;
    private Submission submission;
    private PayerDecision decision;
    private String failure;

    PaRun(UUID id, String patientId, OrderableService service, Instant createdAt) {
        this.id = id;
        this.patientId = patientId;
        this.service = service;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
        history.add(new Transition(null, PaState.CREATED, createdAt, "Prior-auth request for " + service.display()));
    }

    synchronized void moveTo(PaState next, String note, Instant at) {
        if (!state.canMoveTo(next)) {
            throw new IllegalStateException("Illegal transition " + state + " → " + next);
        }
        history.add(new Transition(state, next, at, note));
        state = next;
        updatedAt = at;
        if (next == PaState.FAILED) {
            failure = note;
        }
    }

    public UUID id() { return id; }
    public String patientId() { return patientId; }
    public OrderableService service() { return service; }
    public Instant createdAt() { return createdAt; }
    public synchronized PaState state() { return state; }
    public synchronized Instant updatedAt() { return updatedAt; }
    public synchronized List<Transition> history() { return List.copyOf(history); }
    public synchronized CoverageCard coverage() { return coverage; }
    public synchronized Prefill prefill() { return prefill; }
    public synchronized List<ValidationIssue> issues() { return issues; }
    public synchronized AnswerSet submittedAnswers() { return submittedAnswers; }
    public synchronized Submission submission() { return submission; }
    public synchronized PayerDecision decision() { return decision; }
    public synchronized String failure() { return failure; }

    synchronized void setCoverage(CoverageCard coverage) { this.coverage = coverage; }
    synchronized void setPrefill(Prefill prefill) { this.prefill = prefill; }
    synchronized void setIssues(List<ValidationIssue> issues) { this.issues = List.copyOf(issues); }
    synchronized void setSubmittedAnswers(AnswerSet answers) { this.submittedAnswers = answers; }
    synchronized void setSubmission(Submission submission) { this.submission = submission; }
    synchronized void setDecision(PayerDecision decision) { this.decision = decision; }
}
