package io.github.jordon_byers.fhirpipeline.priorauth.prefill;

import static org.assertj.core.api.Assertions.assertThat;

import ca.uhn.fhir.context.FhirContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.Glp1ReceptorAgonistPolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerValidator;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.ValidationIssue;
import jakarta.validation.Validation;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.hl7.fhir.r4.model.Questionnaire;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ValidationGateTest {

    static final Questionnaire GLP1 =
            new QuestionnaireRegistry(FhirContext.forR4()).get(Glp1ReceptorAgonistPolicy.QUESTIONNAIRE);

    private final ValidationGate gate =
            new ValidationGate(new AnswerValidator(), Validation.buildDefaultValidatorFactory().getValidator());

    private static String answers(String... answers) {
        return "{\"answers\": [" + String.join(",", answers) + "]}";
    }

    private static final String ALL_FOUR = answers(
            "{\"linkId\": \"t2dm-diagnosis\", \"valueBoolean\": true, \"evidence\": [\"Condition/c1\"]}",
            "{\"linkId\": \"metformin-trial\", \"valueBoolean\": false, \"evidence\": [\"MedicationRequest/m-1.2\"]}",
            "{\"linkId\": \"latest-hba1c\", \"valueDecimal\": 6.4, \"evidence\": [\"Observation/o1\"]}",
            "{\"linkId\": \"latest-hba1c-date\", \"valueDate\": \"2026-10-22\", \"evidence\": [\"Observation/o1\"]}");

    private List<String> codes(ValidationGate.Result result) {
        return result.issues().stream().map(ValidationIssue::code).toList();
    }

    @Test
    void cleanOutputParsesWithNoIssuesAndKeepsTypedValues() {
        ValidationGate.Result result = gate.inspectModelOutput(ALL_FOUR, GLP1);

        assertThat(result.parsed()).isTrue();
        assertThat(result.issues()).isEmpty();
        assertThat(result.answers().decimalValue("latest-hba1c")).contains(new BigDecimal("6.4"));
        assertThat(result.answers().booleanValue("metformin-trial")).contains(false);
    }

    @Test
    void oneSurroundingMarkdownFenceIsToleratedAsTransport() {
        assertThat(gate.inspectModelOutput("```json\n" + ALL_FOUR + "\n```", GLP1).parsed()).isTrue();
    }

    /** Each of these must reject the whole output: no partial parse is ever used. */
    @ParameterizedTest
    @ValueSource(strings = {
            "Here you go: {\"answers\": []}",                                                  // prose around JSON
            "{\"answers\": [",                                                                 // truncated
            "{\"answers\": []} and that's all",                                                // trailing text
            "{\"answers\": [], \"confidence\": 0.9}",                                          // unknown top-level field
            "{\"answers\": [{\"linkId\": \"t2dm-diagnosis\", \"valueBoolean\": \"yes\"}]}",    // string for boolean
            "{\"answers\": [{\"linkId\": \"t2dm-diagnosis\", \"valueBoolean\": 1}]}",          // number for boolean
            "{\"answers\": [{\"linkId\": \"latest-hba1c\", \"valueDecimal\": \"6.4\"}]}",      // string for number
            "{\"answers\": [{\"linkId\": \"latest-hba1c-date\", \"valueDate\": \"Oct 22\"}]}", // non-ISO date
            "[{\"linkId\": \"t2dm-diagnosis\", \"valueBoolean\": true}]"                       // array, not object
    })
    void malformedOutputIsRejectedWholesale(String output) {
        ValidationGate.Result result = gate.inspectModelOutput(output, GLP1);

        assertThat(result.parsed()).isFalse();
        assertThat(result.answers().answers()).isEmpty();
        assertThat(codes(result)).containsExactly("malformed-output");
    }

    @Test
    void rejectionReasonsNameTheFieldAndPathWithoutJavaClassNames() {
        String message = gate.inspectModelOutput(answers(
                "{\"linkId\": \"t2dm-diagnosis\", \"valueBoolean\": true, \"confidence\": 0.9}"), GLP1)
                .issues().getFirst().message();

        assertThat(message).contains("'confidence'", "answers[0]").doesNotContain("io.github", "java.");
    }

    @Test
    void parsedOutputIsCheckedAgainstTheQuestionnaire() {
        ValidationGate.Result result = gate.inspectModelOutput(answers(
                "{\"linkId\": \"t2dm-diagnosis\", \"valueDecimal\": 1, \"evidence\": [\"Condition/c1\"]}",
                "{\"linkId\": \"favourite-colour\", \"valueString\": \"blue\", \"evidence\": [\"Patient/p1\"]}"), GLP1);

        assertThat(result.parsed()).isTrue();
        assertThat(codes(result)).contains("wrong-type", "unknown-item", "missing-required");
    }

    @Test
    void uncitedAndBadlyCitedAnswersAreFlaggedForTheReviewer() {
        ValidationGate.Result result = gate.inspectModelOutput(answers(
                "{\"linkId\": \"t2dm-diagnosis\", \"valueBoolean\": true}",
                "{\"linkId\": \"metformin-trial\", \"valueBoolean\": true, \"evidence\": [\"his chart\", \"Observation/\"]}"),
                GLP1);

        assertThat(result.issues()).filteredOn(i -> i.code().equals("no-evidence"))
                .extracting(ValidationIssue::linkId).containsExactly("t2dm-diagnosis");
        assertThat(result.issues()).filteredOn(i -> i.code().equals("bad-evidence")).hasSize(2);
    }

    @Test
    void confirmedAnswersGetStructureAndMeaningChecksButNoCitationRules() {
        var clinician = new io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet(List.of(
                QuestionnaireAnswer.ofBoolean("t2dm-diagnosis", true),
                new QuestionnaireAnswer(" ", true, null, null, null, null, null)));

        assertThat(gate.check(clinician, GLP1)).extracting(ValidationIssue::code).containsExactly("invalid");
    }

    @Test
    void schemaIsGeneratedFromTheRecordAndLimitedToTheQuestionnaire() throws Exception {
        JsonNode schema = new ObjectMapper().readTree(AnswerSchema.forQuestionnaire(GLP1));
        JsonNode answer = schema.at("/properties/answers/items");

        List<String> recordFields = Arrays.stream(QuestionnaireAnswer.class.getRecordComponents())
                .map(RecordComponent::getName).toList();
        assertThat(answer.get("properties").fieldNames()).toIterable().containsExactlyElementsOf(recordFields);
        assertThat(answer.get("additionalProperties").asBoolean()).isFalse();
        assertThat(answer.at("/properties/linkId/enum")).extracting(JsonNode::asText)
                .containsExactly("t2dm-diagnosis", "metformin-trial", "latest-hba1c", "latest-hba1c-date");
        assertThat(answer.at("/properties/evidence/items/pattern").asText()).isEqualTo(AnswerSchema.FHIR_REFERENCE_PATTERN);
    }
}
