package io.github.jordon_byers.fhirpipeline.priorauth.coverage;

import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofBoolean;
import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofDate;
import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofDecimal;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.uhn.fhir.context.FhirContext;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.AdjudicationDecision.Outcome;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class CoveragePoliciesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

    @Test
    void registryIndexesEveryPolicyAndCrdAnswersPerService() {
        CoveragePolicies policies = new CoveragePolicies(
                List.of(new Glp1ReceptorAgonistPolicy(), new ContinuousGlucoseMonitorPolicy(), new ScreeningColonoscopyPolicy()),
                new QuestionnaireRegistry(FhirContext.forR4()));

        assertThat(policies.all()).hasSize(3);
        assertThat(policies.find("screening-colonoscopy").orElseThrow().coverage().priorAuthRequired()).isFalse();
        assertThat(policies.find("glp1-ra").orElseThrow().coverage().questionnaireUrl())
                .isEqualTo(Glp1ReceptorAgonistPolicy.QUESTIONNAIRE);
        assertThat(policies.find("mri-of-everything")).isEmpty();
    }

    @Nested
    class Glp1 {

        private final Glp1ReceptorAgonistPolicy policy = new Glp1ReceptorAgonistPolicy();

        private AdjudicationDecision decide(boolean t2dm, boolean metformin, LocalDate hba1cDate) {
            return policy.adjudicate(new AnswerSet(List.of(
                    ofBoolean("t2dm-diagnosis", t2dm),
                    ofBoolean("metformin-trial", metformin),
                    ofDecimal("latest-hba1c", new BigDecimal("6.2")),
                    ofDate("latest-hba1c-date", hba1cDate))), TODAY);
        }

        @Test
        void approvesWhenEveryCriterionIsMet() {
            assertThat(decide(true, true, TODAY.minusDays(30)).outcome()).isEqualTo(Outcome.APPROVED);
        }

        @Test
        void deniesWithoutTypeTwoDiabetes() {
            AdjudicationDecision decision = decide(false, true, TODAY.minusDays(30));
            assertThat(decision.outcome()).isEqualTo(Outcome.DENIED);
            assertThat(decision.reasons().getFirst()).contains("type 2 diabetes");
        }

        @Test
        void deniesForStepTherapyWhenMetforminWasNeverTried() {
            AdjudicationDecision decision = decide(true, false, TODAY.minusDays(30));
            assertThat(decision.outcome()).isEqualTo(Outcome.DENIED);
            assertThat(decision.reasons().getFirst()).startsWith("Step therapy");
        }

        @Test
        void pendsWhenTheHbA1cIsStaleOrDatedInTheFuture() {
            assertThat(decide(true, true, TODAY.minusDays(181)).outcome()).isEqualTo(Outcome.PENDED);
            assertThat(decide(true, true, TODAY.minusDays(180)).outcome()).isEqualTo(Outcome.APPROVED);
            assertThat(decide(true, true, TODAY.plusDays(1)).outcome()).isEqualTo(Outcome.PENDED);
        }

        @Test
        void pendsForMissingDocumentationInsteadOfTrustingTheSubmitter() {
            AdjudicationDecision decision = policy.adjudicate(
                    new AnswerSet(List.of(ofBoolean("t2dm-diagnosis", true))), TODAY);
            assertThat(decision.outcome()).isEqualTo(Outcome.PENDED);
            assertThat(decision.reasons().getFirst())
                    .contains("metformin-trial", "latest-hba1c", "latest-hba1c-date");
        }

        @Test
        void treatsAnAnswerWithNoValueAsMissing() {
            List<QuestionnaireAnswer> answers = new ArrayList<>(List.of(
                    ofBoolean("t2dm-diagnosis", true),
                    ofBoolean("metformin-trial", true),
                    ofDecimal("latest-hba1c", new BigDecimal("6.2"))));
            answers.add(new QuestionnaireAnswer("latest-hba1c-date", null, null, null, null, null, null));
            assertThat(policy.adjudicate(new AnswerSet(answers), TODAY).outcome()).isEqualTo(Outcome.PENDED);
        }
    }

    @Nested
    class Cgm {

        private final ContinuousGlucoseMonitorPolicy policy = new ContinuousGlucoseMonitorPolicy();

        @Test
        void approvesInsulinTreatedDiabetesAndDeniesOtherwise() {
            assertThat(policy.adjudicate(new AnswerSet(List.of(
                    ofBoolean("diabetes-diagnosis", true), ofBoolean("insulin-therapy", true))), TODAY).outcome())
                    .isEqualTo(Outcome.APPROVED);
            assertThat(policy.adjudicate(new AnswerSet(List.of(
                    ofBoolean("diabetes-diagnosis", true), ofBoolean("insulin-therapy", false))), TODAY).reasons())
                    .containsExactly("Coverage criteria not met: current insulin therapy is required.");
        }
    }

    @Test
    void servicesWithoutPriorAuthRefuseToAdjudicate() {
        assertThatThrownBy(() -> new ScreeningColonoscopyPolicy().adjudicate(AnswerSet.empty(), TODAY))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
