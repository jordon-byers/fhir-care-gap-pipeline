package io.github.jordon_byers.fhirpipeline.priorauth.workflow;

import ca.uhn.fhir.context.FhirContext;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.AdjudicationDecision.Outcome;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoverageCard;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoveragePolicies;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoveragePolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.pas.FhirPayloadValidator;
import io.github.jordon_byers.fhirpipeline.priorauth.pas.PasBundleBuilder;
import io.github.jordon_byers.fhirpipeline.priorauth.payer.PayerClient;
import io.github.jordon_byers.fhirpipeline.priorauth.payer.PayerDecision;
import io.github.jordon_byers.fhirpipeline.priorauth.payer.PayerRejectedException;
import io.github.jordon_byers.fhirpipeline.priorauth.prefill.AnswerSchema;
import io.github.jordon_byers.fhirpipeline.priorauth.prefill.QuestionnairePrefiller;
import io.github.jordon_byers.fhirpipeline.priorauth.prefill.QuestionnairePrefiller.PrefillRequest;
import io.github.jordon_byers.fhirpipeline.priorauth.prefill.ValidationGate;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.ValidationIssue;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.InvalidAnswersException;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.RunNotFoundException;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.RunStateConflictException;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.UnknownServiceException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Questionnaire;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Drives runs through {@link PaState}. Two entry points, because a person sits
 * in the middle: {@link #start} runs until the run ends or needs a clinician,
 * and {@link #review} takes the clinician's confirmed answers through
 * submission and adjudication.
 *
 * <p>Every decision here is deterministic. The pre-filler's output is only
 * ever a proposal: it is validated, shown to a person, and re-validated as
 * confirmed answers before anything is built from it.
 */
@Service
public class PriorAuthWorkflow {

    private static final Logger log = LoggerFactory.getLogger(PriorAuthWorkflow.class);

    private final CoveragePolicies policies;
    /** Raw model output kept on the run for the inspector, capped so a runaway model can't bloat memory. */
    static final int MAX_RAW_OUTPUT_CHARS = 32_000;

    private final QuestionnaireRegistry questionnaires;
    private final ValidationGate gate;
    private final PasBundleBuilder pasBuilder;
    private final FhirPayloadValidator payloadValidator;
    private final PayerClient payer;
    private final FhirContext fhir;
    private final RunStore store;
    private final Clock clock;
    private final QuestionnairePrefiller prefiller;
    private final RunTelemetry telemetry;

    /** Spring's constructor: uses the registered pre-filler, or {@link QuestionnairePrefiller#NONE}. */
    @Autowired
    public PriorAuthWorkflow(CoveragePolicies policies, QuestionnaireRegistry questionnaires, ValidationGate gate,
            PasBundleBuilder pasBuilder, FhirPayloadValidator payloadValidator, PayerClient payer, FhirContext fhir,
            RunStore store, Clock clock, ObjectProvider<QuestionnairePrefiller> prefillers, RunTelemetry telemetry) {
        this(policies, questionnaires, gate, pasBuilder, payloadValidator, payer, fhir, store, clock,
                prefillers.getIfAvailable(() -> QuestionnairePrefiller.NONE), telemetry);
    }

    PriorAuthWorkflow(CoveragePolicies policies, QuestionnaireRegistry questionnaires, ValidationGate gate,
            PasBundleBuilder pasBuilder, FhirPayloadValidator payloadValidator, PayerClient payer, FhirContext fhir,
            RunStore store, Clock clock, QuestionnairePrefiller prefiller, RunTelemetry telemetry) {
        this.policies = policies;
        this.questionnaires = questionnaires;
        this.gate = gate;
        this.pasBuilder = pasBuilder;
        this.payloadValidator = payloadValidator;
        this.payer = payer;
        this.fhir = fhir;
        this.store = store;
        this.clock = clock;
        this.prefiller = prefiller;
        this.telemetry = telemetry;
        log.info("Prior-auth pre-fill step: {}", prefiller.name());
    }

    public PaRun start(String patientId, String serviceCode) {
        return start(patientId, serviceCode, null);
    }

    /**
     * CREATED → COVERAGE_CHECK → (NO_PA_REQUIRED | PREFILL → [VALIDATION →] HUMAN_REVIEW).
     *
     * @param stubScenario passed through to the pre-filler; only the fixture stub reads it
     */
    public PaRun start(String patientId, String serviceCode, String stubScenario) {
        CoveragePolicy policy = policies.find(serviceCode).orElseThrow(() -> new UnknownServiceException(serviceCode));
        PaRun run = new PaRun(UUID.randomUUID(), patientId, policy.service(), clock.instant());
        store.save(run);

        synchronized (run) {
            return telemetry.observe("pa.start", run, span -> {
                runUntilReview(run, policy, stubScenario);
                span.lowCardinalityKeyValue(RunTelemetry.STATE, run.state().name());
                return run;
            });
        }
    }

    private void runUntilReview(PaRun run, CoveragePolicy policy, String stubScenario) {
        move(run, PaState.COVERAGE_CHECK, "Checking coverage requirements (CRD)");
        CoverageCard card = telemetry.observe("pa.coverage_check", run, span -> {
            CoverageCard result = policy.coverage();
            span.lowCardinalityKeyValue(RunTelemetry.PA_REQUIRED, String.valueOf(result.priorAuthRequired()));
            return result;
        });
        run.setCoverage(card);
        if (!card.priorAuthRequired()) {
            move(run, PaState.NO_PA_REQUIRED, card.summary());
            return;
        }

        move(run, PaState.PREFILL, "Pre-filling the payer questionnaire (DTR) with " + prefiller.name());
        Questionnaire questionnaire = questionnaires.get(card.questionnaireUrl());
        String rawOutput;
        try {
            rawOutput = telemetry.observe("pa.prefill", run, span -> {
                span.lowCardinalityKeyValue(RunTelemetry.PREFILLER, prefiller.name());
                String output = prefiller.prefill(new PrefillRequest(run.patientId(), run.service(), questionnaire,
                        today(), AnswerSchema.forQuestionnaire(questionnaire), stubScenario));
                if (output == null) {
                    throw new IllegalStateException("pre-filler returned no output");
                }
                span.highCardinalityKeyValue(RunTelemetry.OUTPUT_CHARS, String.valueOf(output.length()));
                return output;
            });
        } catch (RuntimeException e) {
            // A failed model step degrades to manual entry; it never fails the request.
            log.warn("Pre-fill failed for run {}: {}", run.id(), e.toString());
            run.setPrefill(new PaRun.Prefill(prefiller.name(), AnswerSet.empty(), e.getMessage(), null));
            run.setIssues(gate.check(AnswerSet.empty(), questionnaire));
            move(run, PaState.HUMAN_REVIEW, "Pre-fill failed (" + e.getMessage() + "); falling back to manual entry");
            return;
        }

        move(run, PaState.VALIDATION, "Checking model output against the answer schema, the questionnaire "
                + "and citation rules");
        ValidationGate.Result result = telemetry.observe("pa.validation", run, span -> {
            ValidationGate.Result inspected = gate.inspectModelOutput(rawOutput, questionnaire);
            span.lowCardinalityKeyValue(RunTelemetry.ANSWERS_SOURCE, "model")
                    .lowCardinalityKeyValue(RunTelemetry.GATE_PARSED, String.valueOf(inspected.parsed()));
            RunTelemetry.tagIssues(span, inspected.issues());
            return inspected;
        });
        run.setPrefill(new PaRun.Prefill(prefiller.name(), result.answers(), null, cap(rawOutput)));
        if (!result.parsed()) {
            // Rejected wholesale: nothing half-parsed is shown as a proposal.
            List<ValidationIssue> issues = new ArrayList<>(result.issues());
            issues.addAll(gate.check(AnswerSet.empty(), questionnaire));
            run.setIssues(issues);
            move(run, PaState.HUMAN_REVIEW, "Validation gate rejected the model output ("
                    + result.issues().getFirst().message() + "); falling back to manual entry");
            return;
        }
        run.setIssues(result.issues());
        move(run, PaState.HUMAN_REVIEW, result.issues().isEmpty()
                ? result.answers().answers().size() + " proposed answer(s) passed the gate; awaiting clinician review"
                : result.issues().size() + " issue(s) flagged; awaiting clinician review");
    }

    /** HUMAN_REVIEW → SUBMITTED → APPROVED | DENIED | PENDED | FAILED. */
    public PaRun review(UUID runId, AnswerSet confirmed) {
        PaRun run = find(runId);
        synchronized (run) {
            if (run.state() != PaState.HUMAN_REVIEW) {
                throw new RunStateConflictException("Run " + runId + " is " + run.state() + ", not awaiting review");
            }
            // Rejected answers are the clinician's to fix (a 422), not a failure of the
            // run, so they are returned from the span rather than thrown through it.
            List<ValidationIssue> rejected = telemetry.observe("pa.review", run, span -> {
                List<ValidationIssue> issues = submit(run, confirmed);
                span.lowCardinalityKeyValue(RunTelemetry.STATE, run.state().name());
                return issues;
            });
            if (!rejected.isEmpty()) {
                throw new InvalidAnswersException(rejected);
            }
            return run;
        }
    }

    /** @return the issues if the confirmed answers are rejected; empty once the run has moved on */
    private List<ValidationIssue> submit(PaRun run, AnswerSet confirmed) {
        Questionnaire questionnaire = questionnaires.get(run.coverage().questionnaireUrl());
        List<ValidationIssue> issues = telemetry.observe("pa.validation", run, span -> {
            List<ValidationIssue> found = gate.check(confirmed, questionnaire);
            span.lowCardinalityKeyValue(RunTelemetry.ANSWERS_SOURCE, "clinician");
            RunTelemetry.tagIssues(span, found);
            return found;
        });
        run.setIssues(issues);
        if (!issues.isEmpty()) {
            return issues;
        }
        run.setSubmittedAnswers(confirmed);

        Bundle bundle = telemetry.observe("pa.pas.build", run, span -> pasBuilder.build(run.id().toString(),
                run.patientId(), run.service(), questionnaire, confirmed, clock.instant()));
        String bundleJson = fhir.newJsonParser().encodeResourceToString(bundle);
        FhirPayloadValidator.Report report = telemetry.observe("pa.pas.validate", run, span -> {
            FhirPayloadValidator.Report validated = payloadValidator.validate(bundle);
            span.lowCardinalityKeyValue(RunTelemetry.PAS_VALID, String.valueOf(validated.valid()))
                    .highCardinalityKeyValue(RunTelemetry.PAS_WARNINGS, String.valueOf(validated.warnings().size()));
            return validated;
        });
        run.setSubmission(new PaRun.Submission(bundleJson, report.warnings()));
        move(run, PaState.SUBMITTED, "Clinician confirmed answers; submitting PAS bundle to "
                + PasBundleBuilder.PAYER_NAME);
        if (!report.valid()) {
            // Our bug, not the clinician's: never send a malformed payload.
            move(run, PaState.FAILED, "PAS bundle failed FHIR validation: " + String.join("; ", report.errors()));
            return List.of();
        }

        PayerDecision decision;
        try {
            decision = telemetry.observe("pa.payer.submit", run, span -> {
                try {
                    PayerDecision read = PayerDecision.read(fhir, payer.submit(bundleJson));
                    span.lowCardinalityKeyValue(RunTelemetry.OUTCOME, read.outcome().name());
                    return read;
                } catch (PayerRejectedException e) {
                    span.lowCardinalityKeyValue(RunTelemetry.OUTCOME, "REJECTED");
                    throw e;
                }
            });
        } catch (PayerRejectedException e) {
            move(run, PaState.FAILED, "Payer rejected the submission: " + e.getMessage());
            return List.of();
        }
        run.setDecision(decision);
        PaState outcome = switch (decision.outcome()) {
            case APPROVED -> PaState.APPROVED;
            case DENIED -> PaState.DENIED;
            case PENDED -> PaState.PENDED;
        };
        String summary = decision.outcome() == Outcome.APPROVED
                ? "Approved, authorization " + decision.authorizationNumber()
                : decision.outcome().name().charAt(0) + decision.outcome().name().substring(1).toLowerCase()
                        + ": " + String.join(" ", decision.reasons());
        move(run, outcome, summary);
        return List.of();
    }

    /** Every state change goes through here, so the trace records it. */
    private void move(PaRun run, PaState next, String note) {
        PaState from = run.state();
        run.moveTo(next, note, clock.instant());
        telemetry.transition(from, next);
    }

    public PaRun find(UUID runId) {
        return store.find(runId).orElseThrow(() -> new RunNotFoundException(runId));
    }

    public List<PaRun> recent(int limit) {
        return store.recent(limit);
    }

    public List<PaRun> recent(int limit, String patientId) {
        return store.recent(limit, patientId);
    }

    /** The active pre-filler's display name, e.g. a model name or "none (manual entry)". */
    public String prefillerName() {
        return prefiller.name();
    }

    public CoveragePolicies policies() {
        return policies;
    }

    private static String cap(String rawOutput) {
        return rawOutput.length() <= MAX_RAW_OUTPUT_CHARS
                ? rawOutput
                : rawOutput.substring(0, MAX_RAW_OUTPUT_CHARS) + "\n… [truncated]";
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
