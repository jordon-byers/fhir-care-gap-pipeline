package io.github.jordon_byers.fhirpipeline.priorauth.prefill;

import io.github.jordon_byers.fhirpipeline.priorauth.coverage.OrderableService;
import java.time.LocalDate;
import org.hl7.fhir.r4.model.Questionnaire;

/**
 * The PREFILL step: proposes questionnaire answers from the patient's chart.
 * This is the seam for the LLM step (W7 M5). Register an implementation as a
 * Spring bean and the workflow uses it; with none registered, the workflow
 * proposes nothing and the clinician enters every answer.
 *
 * <p><b>Return the model's output as text, unparsed.</b> The workflow passes
 * it through the {@link ValidationGate}: strict JSON parsing against
 * {@link PrefillRequest#answerSchema()}, then checks against the
 * questionnaire and of every citation. Implementations never deserialize
 * model output themselves, so no path skips validation.
 *
 * <p>Contract for implementations:
 * <ul>
 *   <li>Answer only what the chart supports. Leave an item out rather than
 *       guess; a missing answer is a to-do for the reviewer, a wrong one is a
 *       defect.</li>
 *   <li>Cite the FHIR resources each answer is based on in {@code evidence},
 *       as references like {@code Observation/abc}. Uncited answers are
 *       flagged to the reviewer.</li>
 *   <li>Throwing is allowed and safe: the run falls back to manual entry
 *       instead of failing. So is returning malformed output: the gate
 *       rejects it and the run falls back the same way.</li>
 *   <li>Read only. Never write to the FHIR store or anywhere else.</li>
 * </ul>
 */
public interface QuestionnairePrefiller {

    /**
     * @param answerSchema JSON Schema (draft 2020-12) of the expected output, generated from
     *                     {@code AnswerSet}/{@code QuestionnaireAnswer} with link ids limited to
     *                     this questionnaire's items. Gemini's response schema accepts an OpenAPI
     *                     subset of JSON Schema, so adapt it or let Spring AI's structured-output
     *                     support derive one; the gate enforces the full contract either way.
     * @param stubScenario only read by the fixture stub ({@link FixturePrefiller}); null otherwise
     */
    record PrefillRequest(String patientId, OrderableService service, Questionnaire questionnaire,
            LocalDate requestDate, String answerSchema, String stubScenario) {
    }

    /** @return the model's raw output: JSON matching {@code answerSchema}, ideally */
    String prefill(PrefillRequest request);

    /** Shown in the run history and inspector, e.g. a model name. */
    default String name() {
        return getClass().getSimpleName();
    }

    /** The default when no pre-filler is registered: propose nothing. */
    QuestionnairePrefiller NONE = new QuestionnairePrefiller() {
        @Override
        public String prefill(PrefillRequest request) {
            return "{\"answers\": []}";
        }

        @Override
        public String name() {
            return "none (manual entry)";
        }
    };
}
