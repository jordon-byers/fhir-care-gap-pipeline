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
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerValidator;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.ValidationIssue;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.QuestionnairePrefiller.PrefillRequest;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.InvalidAnswersException;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.RunNotFoundException;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.RunStateConflictException;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.UnknownServiceException;
import jakarta.validation.Validator;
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
    private final QuestionnaireRegistry questionnaires;
    private final AnswerValidator answerValidator;
    private final Validator beanValidator;
    private final PasBundleBuilder pasBuilder;
    private final FhirPayloadValidator payloadValidator;
    private final PayerClient payer;
    private final FhirContext fhir;
    private final RunStore store;
    private final Clock clock;
    private final QuestionnairePrefiller prefiller;

    /** Spring's constructor: uses the registered pre-filler, or {@link QuestionnairePrefiller#NONE}. */
    @Autowired
    public PriorAuthWorkflow(CoveragePolicies policies, QuestionnaireRegistry questionnaires,
            AnswerValidator answerValidator, Validator beanValidator, PasBundleBuilder pasBuilder,
            FhirPayloadValidator payloadValidator, PayerClient payer, FhirContext fhir, RunStore store, Clock clock,
            ObjectProvider<QuestionnairePrefiller> prefillers) {
        this(policies, questionnaires, answerValidator, beanValidator, pasBuilder, payloadValidator, payer, fhir,
                store, clock, prefillers.getIfAvailable(() -> QuestionnairePrefiller.NONE));
    }

    PriorAuthWorkflow(CoveragePolicies policies, QuestionnaireRegistry questionnaires,
            AnswerValidator answerValidator, Validator beanValidator, PasBundleBuilder pasBuilder,
            FhirPayloadValidator payloadValidator, PayerClient payer, FhirContext fhir, RunStore store, Clock clock,
            QuestionnairePrefiller prefiller) {
        this.policies = policies;
        this.questionnaires = questionnaires;
        this.answerValidator = answerValidator;
        this.beanValidator = beanValidator;
        this.pasBuilder = pasBuilder;
        this.payloadValidator = payloadValidator;
        this.payer = payer;
        this.fhir = fhir;
        this.store = store;
        this.clock = clock;
        this.prefiller = prefiller;
        log.info("Prior-auth pre-fill step: {}", prefiller.name());
    }

    /** CREATED → COVERAGE_CHECK → (NO_PA_REQUIRED | PREFILL → [VALIDATION →] HUMAN_REVIEW). */
    public PaRun start(String patientId, String serviceCode) {
        CoveragePolicy policy = policies.find(serviceCode).orElseThrow(() -> new UnknownServiceException(serviceCode));
        PaRun run = new PaRun(UUID.randomUUID(), patientId, policy.service(), clock.instant());
        store.save(run);

        synchronized (run) {
            run.moveTo(PaState.COVERAGE_CHECK, "Checking coverage requirements (CRD)", clock.instant());
            CoverageCard card = policy.coverage();
            run.setCoverage(card);
            if (!card.priorAuthRequired()) {
                run.moveTo(PaState.NO_PA_REQUIRED, card.summary(), clock.instant());
                return run;
            }

            run.moveTo(PaState.PREFILL, "Pre-filling the payer questionnaire (DTR) with " + prefiller.name(),
                    clock.instant());
            Questionnaire questionnaire = questionnaires.get(card.questionnaireUrl());
            AnswerSet proposed;
            try {
                proposed = prefiller.prefill(new PrefillRequest(patientId, policy.service(), questionnaire, today()));
                if (proposed == null) {
                    throw new IllegalStateException("pre-filler returned no answer set");
                }
            } catch (RuntimeException e) {
                // A failed model step degrades to manual entry; it never fails the request.
                log.warn("Pre-fill failed for run {}: {}", run.id(), e.toString());
                run.setPrefill(new PaRun.Prefill(prefiller.name(), AnswerSet.empty(), e.getMessage()));
                run.setIssues(validate(questionnaire, AnswerSet.empty()));
                run.moveTo(PaState.HUMAN_REVIEW, "Pre-fill failed (" + e.getMessage()
                        + "); falling back to manual entry", clock.instant());
                return run;
            }
            run.setPrefill(new PaRun.Prefill(prefiller.name(), proposed, null));

            run.moveTo(PaState.VALIDATION, "Validating " + proposed.answers().size() + " proposed answer(s)",
                    clock.instant());
            List<ValidationIssue> issues = validate(questionnaire, proposed);
            run.setIssues(issues);
            run.moveTo(PaState.HUMAN_REVIEW, issues.isEmpty()
                    ? "Answers valid; awaiting clinician review"
                    : issues.size() + " issue(s) to resolve; awaiting clinician review", clock.instant());
            return run;
        }
    }

    /** HUMAN_REVIEW → SUBMITTED → APPROVED | DENIED | PENDED | FAILED. */
    public PaRun review(UUID runId, AnswerSet confirmed) {
        PaRun run = find(runId);
        synchronized (run) {
            if (run.state() != PaState.HUMAN_REVIEW) {
                throw new RunStateConflictException("Run " + runId + " is " + run.state() + ", not awaiting review");
            }
            Questionnaire questionnaire = questionnaires.get(run.coverage().questionnaireUrl());
            List<ValidationIssue> issues = validate(questionnaire, confirmed);
            if (!issues.isEmpty()) {
                run.setIssues(issues);
                throw new InvalidAnswersException(issues);
            }
            run.setIssues(List.of());
            run.setSubmittedAnswers(confirmed);

            Bundle bundle = pasBuilder.build(runId.toString(), run.patientId(), run.service(), questionnaire,
                    confirmed, clock.instant());
            String bundleJson = fhir.newJsonParser().encodeResourceToString(bundle);
            FhirPayloadValidator.Report report = payloadValidator.validate(bundle);
            run.setSubmission(new PaRun.Submission(bundleJson, report.warnings()));
            run.moveTo(PaState.SUBMITTED, "Clinician confirmed answers; submitting PAS bundle to "
                    + PasBundleBuilder.PAYER_NAME, clock.instant());
            if (!report.valid()) {
                // Our bug, not the clinician's: never send a malformed payload.
                run.moveTo(PaState.FAILED, "PAS bundle failed FHIR validation: " + String.join("; ", report.errors()),
                        clock.instant());
                return run;
            }

            PayerDecision decision;
            try {
                decision = PayerDecision.read(fhir, payer.submit(bundleJson));
            } catch (PayerRejectedException e) {
                run.moveTo(PaState.FAILED, "Payer rejected the submission: " + e.getMessage(), clock.instant());
                return run;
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
            run.moveTo(outcome, summary, clock.instant());
            return run;
        }
    }

    public PaRun find(UUID runId) {
        return store.find(runId).orElseThrow(() -> new RunNotFoundException(runId));
    }

    public List<PaRun> recent(int limit) {
        return store.recent(limit);
    }

    public CoveragePolicies policies() {
        return policies;
    }

    /** Structural (Bean Validation) then semantic (against the questionnaire). */
    private List<ValidationIssue> validate(Questionnaire questionnaire, AnswerSet answers) {
        List<ValidationIssue> issues = new ArrayList<>();
        beanValidator.validate(answers).forEach(v -> issues.add(
                new ValidationIssue(null, "invalid", v.getPropertyPath() + " " + v.getMessage())));
        if (issues.isEmpty()) {
            issues.addAll(answerValidator.validate(questionnaire, answers));
        }
        return issues;
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
