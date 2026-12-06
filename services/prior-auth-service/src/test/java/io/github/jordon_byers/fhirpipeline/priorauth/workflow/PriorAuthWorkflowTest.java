package io.github.jordon_byers.fhirpipeline.priorauth.workflow;

import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofBoolean;
import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofDate;
import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofDecimal;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.uhn.fhir.context.FhirContext;
import io.github.jordon_byers.fhirpipeline.priorauth.config.FhirConfig;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.ContinuousGlucoseMonitorPolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoveragePolicies;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.Glp1ReceptorAgonistPolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.ScreeningColonoscopyPolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.pas.FhirPayloadValidator;
import io.github.jordon_byers.fhirpipeline.priorauth.pas.PasBundleBuilder;
import io.github.jordon_byers.fhirpipeline.priorauth.payer.MockPayer;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerValidator;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.ValidationIssue;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.InvalidAnswersException;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.RunStateConflictException;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.UnknownServiceException;
import jakarta.validation.Validation;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The whole workflow with real collaborators; only the pre-filler varies per test. */
class PriorAuthWorkflowTest {

    static final FhirContext FHIR = FhirContext.forR4();
    static final QuestionnaireRegistry QUESTIONNAIRES = new QuestionnaireRegistry(FHIR);
    static final CoveragePolicies POLICIES = new CoveragePolicies(
            List.of(new Glp1ReceptorAgonistPolicy(), new ContinuousGlucoseMonitorPolicy(), new ScreeningColonoscopyPolicy()),
            QUESTIONNAIRES);
    static final FhirPayloadValidator PAYLOAD_VALIDATOR = new FhirPayloadValidator(new FhirConfig().fhirValidator(FHIR, new QuestionnaireRegistry(FHIR)));
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T15:00:00Z"), ZoneOffset.UTC);
    static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

    static AnswerSet glp1Answers(boolean metformin) {
        return new AnswerSet(List.of(
                ofBoolean("t2dm-diagnosis", true),
                ofBoolean("metformin-trial", metformin),
                ofDecimal("latest-hba1c", new BigDecimal("6.3")),
                ofDate("latest-hba1c-date", TODAY.minusDays(40))));
    }

    static PriorAuthWorkflow workflow(QuestionnairePrefiller prefiller) {
        return new PriorAuthWorkflow(POLICIES, QUESTIONNAIRES, new AnswerValidator(),
                Validation.buildDefaultValidatorFactory().getValidator(), new PasBundleBuilder(), PAYLOAD_VALIDATOR,
                new MockPayer(FHIR, POLICIES, CLOCK), FHIR, new RunStore(), CLOCK, prefiller);
    }

    static List<PaState> path(PaRun run) {
        return run.history().stream().map(PaRun.Transition::to).toList();
    }

    @Test
    void servicesWithoutPriorAuthEndAtTheCoverageCheck() {
        PaRun run = workflow(QuestionnairePrefiller.NONE).start("patient-1", "screening-colonoscopy");

        assertThat(path(run)).containsExactly(PaState.CREATED, PaState.COVERAGE_CHECK, PaState.NO_PA_REQUIRED);
        assertThat(run.coverage().priorAuthRequired()).isFalse();
    }

    @Test
    void withoutAPrefillerTheClinicianGetsEveryRequiredItemAsATodo() {
        PaRun run = workflow(QuestionnairePrefiller.NONE).start("patient-1", "glp1-ra");

        assertThat(run.state()).isEqualTo(PaState.HUMAN_REVIEW);
        assertThat(run.prefill().source()).isEqualTo("none (manual entry)");
        assertThat(run.issues()).extracting(ValidationIssue::code).containsOnly("missing-required").hasSize(4);
    }

    @Test
    void proposedAnswersAreValidatedBeforeReview() {
        PaRun run = workflow(request -> glp1Answers(true)).start("patient-1", "glp1-ra");

        assertThat(path(run)).containsExactly(PaState.CREATED, PaState.COVERAGE_CHECK, PaState.PREFILL,
                PaState.VALIDATION, PaState.HUMAN_REVIEW);
        assertThat(run.issues()).isEmpty();
        assertThat(run.prefill().answers().answers()).hasSize(4);
    }

    @Test
    void malformedProposalsAreFlaggedNotTrusted() {
        QuestionnairePrefiller sloppy = request -> new AnswerSet(List.of(
                QuestionnaireAnswer.ofString("t2dm-diagnosis", "yes, probably"),
                ofBoolean("favourite-colour", true)));

        PaRun run = workflow(sloppy).start("patient-1", "glp1-ra");

        assertThat(run.state()).isEqualTo(PaState.HUMAN_REVIEW);
        assertThat(run.issues()).extracting(ValidationIssue::code)
                .contains("wrong-type", "unknown-item", "missing-required");
    }

    @Test
    void aFailingPrefillerDegradesToManualEntryInsteadOfFailingTheRun() {
        PaRun run = workflow(request -> {
            throw new IllegalStateException("model timed out");
        }).start("patient-1", "glp1-ra");

        assertThat(path(run)).containsExactly(PaState.CREATED, PaState.COVERAGE_CHECK, PaState.PREFILL,
                PaState.HUMAN_REVIEW);
        assertThat(run.prefill().error()).isEqualTo("model timed out");
        assertThat(run.history().getLast().note()).contains("falling back to manual entry");
    }

    @Test
    void confirmedAnswersAreSubmittedAndApproved() {
        PriorAuthWorkflow workflow = workflow(QuestionnairePrefiller.NONE);
        PaRun run = workflow.start("patient-1", "glp1-ra");

        workflow.review(run.id(), glp1Answers(true));

        assertThat(run.state()).isEqualTo(PaState.APPROVED);
        assertThat(run.decision().authorizationNumber()).startsWith("PA-");
        assertThat(run.submission().bundleJson()).contains("\"use\":\"preauthorization\"");
        assertThat(run.history().getLast().note()).startsWith("Approved, authorization PA-");
    }

    @Test
    void stepTherapyFailureIsDeniedWithTheRuleBasedReason() {
        PriorAuthWorkflow workflow = workflow(QuestionnairePrefiller.NONE);
        PaRun run = workflow.start("patient-1", "glp1-ra");

        workflow.review(run.id(), glp1Answers(false));

        assertThat(run.state()).isEqualTo(PaState.DENIED);
        assertThat(run.decision().reasons()).singleElement().asString().startsWith("Step therapy");
    }

    @Test
    void invalidConfirmedAnswersAreRejectedAndTheRunStaysInReview() {
        PriorAuthWorkflow workflow = workflow(QuestionnairePrefiller.NONE);
        PaRun run = workflow.start("patient-1", "glp1-ra");

        assertThatThrownBy(() -> workflow.review(run.id(), new AnswerSet(List.of(ofBoolean("t2dm-diagnosis", true)))))
                .isInstanceOf(InvalidAnswersException.class);
        assertThat(run.state()).isEqualTo(PaState.HUMAN_REVIEW);
        assertThat(run.issues()).hasSize(3);
    }

    @Test
    void aRunCanOnlyBeReviewedOnce() {
        PriorAuthWorkflow workflow = workflow(QuestionnairePrefiller.NONE);
        PaRun run = workflow.start("patient-1", "glp1-ra");
        workflow.review(run.id(), glp1Answers(true));

        assertThatThrownBy(() -> workflow.review(run.id(), glp1Answers(true)))
                .isInstanceOf(RunStateConflictException.class);
    }

    @Test
    void unknownServicesAreRejectedBeforeARunExists() {
        PriorAuthWorkflow workflow = workflow(QuestionnairePrefiller.NONE);

        assertThatThrownBy(() -> workflow.start("patient-1", "mri-of-everything"))
                .isInstanceOf(UnknownServiceException.class);
        assertThat(workflow.recent(10)).isEmpty();
    }
}
