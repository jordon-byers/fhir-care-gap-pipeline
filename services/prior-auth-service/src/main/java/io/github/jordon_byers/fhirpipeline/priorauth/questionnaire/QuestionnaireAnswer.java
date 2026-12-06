package io.github.jordon_byers.fhirpipeline.priorauth.questionnaire;

import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * One answer to a payer questionnaire item. This record is the contract the
 * pre-fill step (human or model) produces, so its JSON shape is what a model
 * is asked to emit.
 *
 * <p>Exactly one {@code value*} field must be set, matching the item's type;
 * {@link AnswerValidator} enforces that against the questionnaire. FHIR's
 * {@code value[x]} is modeled as optional typed fields rather than a
 * polymorphic value so the JSON Schema stays flat and easy to generate.
 *
 * @param evidence  FHIR references the answer is based on, e.g. {@code Observation/abc};
 *                  empty for answers a clinician entered directly
 * @param rationale short explanation of how the answer was derived
 */
public record QuestionnaireAnswer(
        @NotBlank String linkId,
        Boolean valueBoolean,
        BigDecimal valueDecimal,
        LocalDate valueDate,
        String valueString,
        List<String> evidence,
        String rationale) {

    public QuestionnaireAnswer {
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
    }

    public static QuestionnaireAnswer ofBoolean(String linkId, boolean value) {
        return new QuestionnaireAnswer(linkId, value, null, null, null, List.of(), null);
    }

    public static QuestionnaireAnswer ofDecimal(String linkId, BigDecimal value) {
        return new QuestionnaireAnswer(linkId, null, value, null, null, List.of(), null);
    }

    public static QuestionnaireAnswer ofDate(String linkId, LocalDate value) {
        return new QuestionnaireAnswer(linkId, null, null, value, null, List.of(), null);
    }

    public static QuestionnaireAnswer ofString(String linkId, String value) {
        return new QuestionnaireAnswer(linkId, null, null, null, value, List.of(), null);
    }

    /** Number of value fields set; a valid answer has exactly one. */
    int valueCount() {
        int n = 0;
        if (valueBoolean != null) n++;
        if (valueDecimal != null) n++;
        if (valueDate != null) n++;
        if (valueString != null) n++;
        return n;
    }
}
