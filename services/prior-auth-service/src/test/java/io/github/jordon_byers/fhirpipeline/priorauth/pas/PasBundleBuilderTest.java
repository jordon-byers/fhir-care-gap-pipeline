package io.github.jordon_byers.fhirpipeline.priorauth.pas;

import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofBoolean;
import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofDate;
import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofDecimal;
import static org.assertj.core.api.Assertions.assertThat;

import ca.uhn.fhir.context.FhirContext;
import io.github.jordon_byers.fhirpipeline.priorauth.config.FhirConfig;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.Glp1ReceptorAgonistPolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Claim;
import org.hl7.fhir.r4.model.QuestionnaireResponse;
import org.junit.jupiter.api.Test;

/**
 * The "zero malformed payloads" check: a real submission, built by the real
 * builder, validated against the base R4 profiles by the real validator.
 */
class PasBundleBuilderTest {

    static final FhirContext FHIR = FhirContext.forR4();
    static final FhirPayloadValidator VALIDATOR =
            new FhirPayloadValidator(new FhirConfig().fhirValidator(FHIR, new QuestionnaireRegistry(FHIR)));
    static final QuestionnaireRegistry QUESTIONNAIRES = new QuestionnaireRegistry(FHIR);
    static final Instant CREATED = Instant.parse("2026-12-01T15:00:00Z");

    static Bundle glp1Bundle(String runId) {
        return new PasBundleBuilder().build(runId, "6f7acde5-db81-4361-82cf-886893a3280c",
                new Glp1ReceptorAgonistPolicy().service(),
                QUESTIONNAIRES.get(Glp1ReceptorAgonistPolicy.QUESTIONNAIRE),
                new AnswerSet(List.of(
                        ofBoolean("t2dm-diagnosis", true),
                        ofBoolean("metformin-trial", true),
                        ofDecimal("latest-hba1c", new BigDecimal("6.1")),
                        ofDate("latest-hba1c-date", LocalDate.of(2026, 10, 15)))),
                CREATED);
    }

    @Test
    void submissionValidatesAgainstBaseR4ProfilesWithZeroErrors() {
        FhirPayloadValidator.Report report = VALIDATOR.validate(glp1Bundle("run-1"));

        assertThat(report.errors()).isEmpty();
    }

    @Test
    void validatorIsNotVacuous_itCatchesAClaimMissingRequiredElements() {
        Bundle bundle = glp1Bundle("run-1");
        Claim claim = (Claim) bundle.getEntryFirstRep().getResource();
        claim.setStatus(null);       // Claim.status is 1..1
        claim.getInsurance().clear(); // Claim.insurance is 1..*

        FhirPayloadValidator.Report report = VALIDATOR.validate(bundle);

        assertThat(report.errors())
                .anySatisfy(e -> assertThat(e).contains("Claim.status"))
                .anySatisfy(e -> assertThat(e).contains("Claim.insurance"));
    }

    @Test
    void validatorResolvesThePayerQuestionnaire() {
        FhirPayloadValidator.Report report = VALIDATOR.validate(glp1Bundle("run-1"));

        assertThat(report.warnings()).noneSatisfy(w -> assertThat(w).contains("could not be resolved"));
    }

    @Test
    void validatorChecksAnswersAgainstTheQuestionnaireIndependently() {
        Bundle bundle = glp1Bundle("run-1");
        QuestionnaireResponse response = (QuestionnaireResponse) bundle.getEntry().getLast().getResource();
        // Bypass AnswerValidator: a text answer to a boolean question, and a required item removed.
        response.getItem().getFirst().getAnswerFirstRep().setValue(new org.hl7.fhir.r4.model.StringType("yes"));
        response.getItem().remove(1);

        FhirPayloadValidator.Report report = VALIDATOR.validate(bundle);

        assertThat(report.errors())
                .anySatisfy(e -> assertThat(e).contains("item[0]").contains("must be of the type boolean"))
                .anySatisfy(e -> assertThat(e).contains("required item 'metformin-trial'"));
    }

    @Test
    void claimIsAPreauthorizationReferencingTheCompletedQuestionnaire() {
        Bundle bundle = glp1Bundle("run-1");
        Claim claim = (Claim) bundle.getEntryFirstRep().getResource();

        assertThat(claim.getUse()).isEqualTo(Claim.Use.PREAUTHORIZATION);
        assertThat(claim.getItemFirstRep().getProductOrService().getCodingFirstRep().getCode()).isEqualTo("glp1-ra");
        String responseRef = claim.getSupportingInfoFirstRep().getValueReference().getReference();
        QuestionnaireResponse response = bundle.getEntry().stream()
                .filter(e -> e.getFullUrl().equals(responseRef))
                .map(e -> (QuestionnaireResponse) e.getResource())
                .findFirst().orElseThrow();
        assertThat(response.getStatus()).isEqualTo(QuestionnaireResponse.QuestionnaireResponseStatus.COMPLETED);
        assertThat(response.getItem()).extracting(QuestionnaireResponse.QuestionnaireResponseItemComponent::getLinkId)
                .containsExactly("t2dm-diagnosis", "metformin-trial", "latest-hba1c", "latest-hba1c-date");
        assertThat(response.getItem().get(2).getAnswerFirstRep().getValueDecimalType().getValueAsString())
                .isEqualTo("6.1");
    }

    @Test
    void rebuildingTheSameRunProducesTheSameEntryIds() {
        assertThat(glp1Bundle("run-1").getEntry()).extracting(Bundle.BundleEntryComponent::getFullUrl)
                .containsExactlyElementsOf(glp1Bundle("run-1").getEntry().stream().map(e -> e.getFullUrl()).toList());
        assertThat(glp1Bundle("run-2").getEntryFirstRep().getFullUrl())
                .isNotEqualTo(glp1Bundle("run-1").getEntryFirstRep().getFullUrl());
    }
}
