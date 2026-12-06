package io.github.jordon_byers.fhirpipeline.priorauth.prefill;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.hl7.fhir.r4.model.Questionnaire;

/**
 * The JSON Schema a pre-filler's output must match, generated from the
 * {@link QuestionnaireAnswer} record so the schema the model sees and the
 * type the gate parses into cannot drift apart. Adding a record component
 * without a mapping here fails loudly rather than silently omitting it.
 */
public final class AnswerSchema {

    /** A FHIR relative reference: {@code ResourceType/id}. */
    public static final String FHIR_REFERENCE_PATTERN = "^[A-Z][A-Za-z]+/[A-Za-z0-9\\-.]{1,64}$";

    private static final ObjectMapper JSON = new ObjectMapper();

    private AnswerSchema() {
    }

    public static String forQuestionnaire(Questionnaire questionnaire) {
        ObjectNode answer = JSON.createObjectNode()
                .put("type", "object")
                .put("additionalProperties", false);
        answer.putArray("required").add("linkId");
        ObjectNode properties = answer.putObject("properties");
        for (RecordComponent component : QuestionnaireAnswer.class.getRecordComponents()) {
            properties.set(component.getName(), property(component, questionnaire));
        }

        ObjectNode root = JSON.createObjectNode()
                .put("$schema", "https://json-schema.org/draft/2020-12/schema")
                .put("title", "Answers to " + questionnaire.getTitle())
                .put("type", "object")
                .put("additionalProperties", false);
        root.putArray("required").add("answers");
        ObjectNode answers = root.putObject("properties").putObject("answers");
        answers.put("type", "array");
        answers.set("items", answer);
        return root.toPrettyString();
    }

    private static ObjectNode property(RecordComponent component, Questionnaire questionnaire) {
        ObjectNode node = JSON.createObjectNode();
        Class<?> type = component.getType();
        if (component.getName().equals("linkId")) {
            node.put("type", "string");
            ArrayNode allowed = node.putArray("enum");
            StringBuilder description = new StringBuilder("The question answered. One of: ");
            for (Questionnaire.QuestionnaireItemComponent item : questionnaire.getItem()) {
                allowed.add(item.getLinkId());
                description.append(item.getLinkId()).append(" (").append(item.getType().toCode()).append(", ")
                        .append(item.getRequired() ? "required" : "optional").append("): ")
                        .append(item.getText()).append("; ");
            }
            node.put("description", description.toString().trim());
        } else if (type == Boolean.class) {
            node.put("type", "boolean").put("description", "Answer to a boolean question");
        } else if (type == BigDecimal.class) {
            node.put("type", "number").put("description", "Answer to a decimal question");
        } else if (type == LocalDate.class) {
            node.put("type", "string").put("format", "date").put("description", "Answer to a date question (YYYY-MM-DD)");
        } else if (type == String.class) {
            node.put("type", "string").put("description", component.getName().equals("rationale")
                    ? "One or two sentences on how the answer was derived from the chart"
                    : "Answer to a text question");
        } else if (type == List.class && component.getGenericType() instanceof ParameterizedType p
                && p.getActualTypeArguments()[0] == String.class) {
            node.put("type", "array").put("description",
                    "FHIR references the answer is based on, e.g. Observation/abc123");
            node.putObject("items").put("type", "string").put("pattern", FHIR_REFERENCE_PATTERN);
        } else {
            throw new IllegalStateException("No JSON Schema mapping for QuestionnaireAnswer." + component.getName());
        }
        return node;
    }
}
