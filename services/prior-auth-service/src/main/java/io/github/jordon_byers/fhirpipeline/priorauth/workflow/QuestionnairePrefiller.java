package io.github.jordon_byers.fhirpipeline.priorauth.workflow;

import io.github.jordon_byers.fhirpipeline.priorauth.coverage.OrderableService;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import java.time.LocalDate;
import org.hl7.fhir.r4.model.Questionnaire;

/**
 * The PREFILL step: proposes questionnaire answers from the patient's chart.
 * This is the seam for the LLM step (W7 M5). Register an implementation as a
 * Spring bean and the workflow uses it; with none registered, the workflow
 * proposes nothing and the clinician enters every answer.
 *
 * <p>Contract for implementations:
 * <ul>
 *   <li>Answer only what the chart supports. Leave an item out rather than
 *       guess; a missing answer is a to-do for the reviewer, a wrong one is a
 *       defect.</li>
 *   <li>Put the FHIR references each answer is based on in
 *       {@code evidence}, e.g. {@code Observation/abc}.</li>
 *   <li>Throwing is allowed and safe: the run falls back to manual entry
 *       instead of failing. Output is validated before anyone sees it, so
 *       malformed answers are caught, not trusted.</li>
 *   <li>Read only. Never write to the FHIR store or anywhere else.</li>
 * </ul>
 */
public interface QuestionnairePrefiller {

    record PrefillRequest(String patientId, OrderableService service, Questionnaire questionnaire,
            LocalDate requestDate) {
    }

    AnswerSet prefill(PrefillRequest request);

    /** Shown in the run history and inspector, e.g. a model name. */
    default String name() {
        return getClass().getSimpleName();
    }

    /** The default when no pre-filler is registered: propose nothing. */
    QuestionnairePrefiller NONE = new QuestionnairePrefiller() {
        @Override
        public AnswerSet prefill(PrefillRequest request) {
            return AnswerSet.empty();
        }

        @Override
        public String name() {
            return "none (manual entry)";
        }
    };
}
