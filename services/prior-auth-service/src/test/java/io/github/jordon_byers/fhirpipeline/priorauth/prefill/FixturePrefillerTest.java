package io.github.jordon_byers.fhirpipeline.priorauth.prefill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.uhn.fhir.context.FhirContext;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.ContinuousGlucoseMonitorPolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoveragePolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.Glp1ReceptorAgonistPolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.prefill.FixturePrefiller.Scenario;
import io.github.jordon_byers.fhirpipeline.priorauth.prefill.QuestionnairePrefiller.PrefillRequest;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerValidator;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.ValidationIssue;
import jakarta.validation.Validation;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;
import org.hl7.fhir.r4.model.Questionnaire;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Each canned misbehaviour, through the real gate: the outcome the gate must produce for it. */
class FixturePrefillerTest {

    static final QuestionnaireRegistry QUESTIONNAIRES = new QuestionnaireRegistry(FhirContext.forR4());
    static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

    private final FixturePrefiller stub = new FixturePrefiller();
    private final ValidationGate gate =
            new ValidationGate(new AnswerValidator(), Validation.buildDefaultValidatorFactory().getValidator());

    private static PrefillRequest request(CoveragePolicy policy, String scenario) {
        Questionnaire q = QUESTIONNAIRES.get(policy.coverage().questionnaireUrl());
        return new PrefillRequest("patient-1", policy.service(), q, TODAY, AnswerSchema.forQuestionnaire(q), scenario);
    }

    static Stream<Arguments> scenarios() {
        return Stream.of(new Glp1ReceptorAgonistPolicy(), new ContinuousGlucoseMonitorPolicy()).flatMap(policy -> Stream.of(
                Arguments.of(policy, "complete", true, List.of()),
                Arguments.of(policy, "fenced", true, List.of()),
                Arguments.of(policy, "partial", true, policy instanceof Glp1ReceptorAgonistPolicy
                        ? List.of("missing-required") : List.of()), // CGM's last item is optional
                Arguments.of(policy, "malformed-json", false, List.of("malformed-output")),
                Arguments.of(policy, "schema-violation", false, List.of("malformed-output")),
                Arguments.of(policy, "hallucinated-item", true, List.of("unknown-item")),
                Arguments.of(policy, "no-evidence", true, List.of("no-evidence"))));
    }

    @ParameterizedTest(name = "{0} / {1}")
    @MethodSource("scenarios")
    void eachScenarioGetsTheGateOutcomeItMimics(CoveragePolicy policy, String scenario, boolean parsed,
            List<String> expectedCodes) {
        Questionnaire q = QUESTIONNAIRES.get(policy.coverage().questionnaireUrl());
        ValidationGate.Result result = gate.inspectModelOutput(stub.prefill(request(policy, scenario)), q);

        assertThat(result.parsed()).isEqualTo(parsed);
        assertThat(result.issues()).extracting(ValidationIssue::code).containsOnlyElementsOf(expectedCodes);
        if (!expectedCodes.isEmpty()) {
            assertThat(result.issues()).extracting(ValidationIssue::code).containsAll(expectedCodes);
        }
    }

    @Test
    void timeoutThrowsSoTheWorkflowFallsBack() {
        assertThatThrownBy(() -> stub.prefill(request(new Glp1ReceptorAgonistPolicy(), "timeout")))
                .hasMessageContaining("timed out");
    }

    @Test
    void noScenarioMeansComplete() {
        assertThat(stub.prefill(request(new Glp1ReceptorAgonistPolicy(), null)))
                .isEqualTo(stub.prefill(request(new Glp1ReceptorAgonistPolicy(), "complete")));
    }

    @Test
    void unknownScenariosNameTheValidOnes() {
        assertThatThrownBy(() -> stub.prefill(request(new Glp1ReceptorAgonistPolicy(), "sarcastic")))
                .hasMessageContaining("'sarcastic'").hasMessageContaining("malformed-json");
        assertThat(Scenario.parse(" Hallucinated-Item ")).isEqualTo(Scenario.HALLUCINATED_ITEM);
    }

    @Test
    void datesAreRelativeToTheRequestDate() {
        assertThat(FixturePrefiller.resolveDates("\"{{today-40d}}\", \"{{today}}\"", TODAY))
                .isEqualTo("\"2026-10-22\", \"2026-12-01\"");
        assertThat(stub.prefill(request(new Glp1ReceptorAgonistPolicy(), "complete"))).contains("2026-10-22");
    }
}
