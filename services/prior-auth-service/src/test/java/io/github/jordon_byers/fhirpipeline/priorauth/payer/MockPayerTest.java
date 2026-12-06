package io.github.jordon_byers.fhirpipeline.priorauth.payer;

import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofBoolean;
import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofDate;
import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofDecimal;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.uhn.fhir.context.FhirContext;
import io.github.jordon_byers.fhirpipeline.priorauth.config.FhirConfig;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.AdjudicationDecision.Outcome;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.ContinuousGlucoseMonitorPolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoveragePolicies;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.Glp1ReceptorAgonistPolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.ScreeningColonoscopyPolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.pas.FhirPayloadValidator;
import io.github.jordon_byers.fhirpipeline.priorauth.pas.PasBundleBuilder;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.hl7.fhir.r4.model.ClaimResponse;
import org.junit.jupiter.api.Test;

/** Round trips through FHIR JSON: builder → wire → payer → wire → submitter. */
class MockPayerTest {

    static final FhirContext FHIR = FhirContext.forR4();
    static final QuestionnaireRegistry QUESTIONNAIRES = new QuestionnaireRegistry(FHIR);
    static final Instant NOW = Instant.parse("2026-12-01T15:00:00Z");

    private final MockPayer payer = new MockPayer(FHIR,
            new CoveragePolicies(List.of(new Glp1ReceptorAgonistPolicy(), new ContinuousGlucoseMonitorPolicy(),
                    new ScreeningColonoscopyPolicy()), QUESTIONNAIRES),
            Clock.fixed(NOW, ZoneOffset.UTC));

    private static String glp1Submission(String runId, boolean metformin, LocalDate hba1cDate) {
        return FHIR.newJsonParser().encodeResourceToString(new PasBundleBuilder().build(runId, "patient-1",
                new Glp1ReceptorAgonistPolicy().service(),
                QUESTIONNAIRES.get(Glp1ReceptorAgonistPolicy.QUESTIONNAIRE),
                new AnswerSet(List.of(
                        ofBoolean("t2dm-diagnosis", true),
                        ofBoolean("metformin-trial", metformin),
                        ofDecimal("latest-hba1c", new BigDecimal("6.0")),
                        ofDate("latest-hba1c-date", hba1cDate))),
                NOW));
    }

    @Test
    void approvesWithAnAuthorizationNumberInAValidClaimResponse() {
        String response = payer.submit(glp1Submission("run-1", true, LocalDate.of(2026, 11, 1)));
        PayerDecision decision = PayerDecision.read(FHIR, response);

        assertThat(decision.outcome()).isEqualTo(Outcome.APPROVED);
        assertThat(decision.authorizationNumber()).matches("PA-[0-9A-F]{8}");
        FhirPayloadValidator validator = new FhirPayloadValidator(new FhirConfig().fhirValidator(FHIR, new QuestionnaireRegistry(FHIR)));
        assertThat(validator.validate(FHIR.newJsonParser().parseResource(ClaimResponse.class, response)).errors())
                .isEmpty();
    }

    @Test
    void deniesWithTheRuleBasedReasonAndNoAuthorization() {
        PayerDecision decision = PayerDecision.read(FHIR,
                payer.submit(glp1Submission("run-2", false, LocalDate.of(2026, 11, 1))));

        assertThat(decision.outcome()).isEqualTo(Outcome.DENIED);
        assertThat(decision.reasons()).singleElement().asString().startsWith("Step therapy");
        assertThat(decision.authorizationNumber()).isNull();
    }

    @Test
    void pendsAStaleHbA1cAsQueued() {
        String response = payer.submit(glp1Submission("run-3", true, LocalDate.of(2025, 1, 1)));

        assertThat(PayerDecision.read(FHIR, response).outcome()).isEqualTo(Outcome.PENDED);
        assertThat(FHIR.newJsonParser().parseResource(ClaimResponse.class, response).getOutcome().toCode())
                .isEqualTo("queued");
    }

    @Test
    void resubmittingTheSameRequestReturnsTheSameAuthorizationNumber() {
        String submission = glp1Submission("run-4", true, LocalDate.of(2026, 11, 1));

        assertThat(PayerDecision.read(FHIR, payer.submit(submission)).authorizationNumber())
                .isEqualTo(PayerDecision.read(FHIR, payer.submit(submission)).authorizationNumber());
    }

    @Test
    void rejectsSubmissionsItCannotProcess() {
        assertThatThrownBy(() -> payer.submit("{not json")).isInstanceOf(PayerRejectedException.class);
        assertThatThrownBy(() -> payer.submit("{\"resourceType\":\"Bundle\",\"type\":\"collection\"}"))
                .isInstanceOf(PayerRejectedException.class)
                .hasMessageContaining("no Claim");
    }
}
