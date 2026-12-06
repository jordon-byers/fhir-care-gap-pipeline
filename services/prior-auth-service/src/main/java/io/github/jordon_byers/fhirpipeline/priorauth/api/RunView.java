package io.github.jordon_byers.fhirpipeline.priorauth.api;

import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoverageCard;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.OrderableService;
import io.github.jordon_byers.fhirpipeline.priorauth.payer.PayerDecision;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry.Question;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.ValidationIssue;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.PaRun;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.PaState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Everything the run inspector shows about one run: where it is in the graph,
 * how it got there, and every artifact along the way (coverage card,
 * proposed and confirmed answers, the PAS bundle, the payer's response).
 */
public record RunView(
        UUID id,
        String patientId,
        OrderableService service,
        PaState state,
        PaState.Kind stateKind,
        Instant createdAt,
        Instant updatedAt,
        CoverageCard coverage,
        List<Question> questions,
        PaRun.Prefill prefill,
        List<ValidationIssue> issues,
        AnswerSet submittedAnswers,
        PaRun.Submission submission,
        PayerDecision decision,
        String failure,
        List<PaRun.Transition> history) {

    static RunView of(PaRun run, List<Question> questions) {
        synchronized (run) {
            return new RunView(run.id(), run.patientId(), run.service(), run.state(), run.state().kind(),
                    run.createdAt(), run.updatedAt(), run.coverage(), questions, run.prefill(), run.issues(),
                    run.submittedAnswers(), run.submission(), run.decision(), run.failure(), run.history());
        }
    }

    /** A row in the recent-runs list. */
    public record Summary(UUID id, String patientId, String serviceDisplay, PaState state, Instant updatedAt) {

        static Summary of(PaRun run) {
            return new Summary(run.id(), run.patientId(), run.service().display(), run.state(), run.updatedAt());
        }
    }
}
