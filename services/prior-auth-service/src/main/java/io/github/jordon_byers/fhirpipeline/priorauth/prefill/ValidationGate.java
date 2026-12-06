package io.github.jordon_byers.fhirpipeline.priorauth.prefill;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerValidator;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.ValidationIssue;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.hl7.fhir.r4.model.Questionnaire;
import org.springframework.stereotype.Component;

/**
 * Everything entering the workflow as answers passes through here. For model
 * output, in order:
 *
 * <ol>
 *   <li><b>Strict parse</b> into {@link AnswerSet}: unknown fields, wrong
 *       JSON types ({@code "yes"} or {@code 1} for a boolean), non-ISO dates
 *       and trailing text are rejected. A parse failure rejects the whole
 *       output ({@code malformed-output}): nothing half-parsed is used.</li>
 *   <li><b>Structural</b> checks (Bean Validation on the records).</li>
 *   <li><b>Semantic</b> checks against the questionnaire
 *       ({@link AnswerValidator}).</li>
 *   <li><b>Provenance</b> checks: each answer should cite evidence
 *       ({@code no-evidence}), as well-formed FHIR references
 *       ({@code bad-evidence}).</li>
 * </ol>
 *
 * <p>Steps 2 and 3 also check a clinician's confirmed answers
 * ({@link #check}); provenance rules apply to model output only. Issues on
 * parsed output don't block anything by themselves: they are shown to the
 * reviewer, and the confirmed answers are checked again before submission.
 */
@Component
public class ValidationGate {

    /** Outcome of inspecting model output. */
    public record Result(boolean parsed, AnswerSet answers, List<ValidationIssue> issues) {
    }

    private static final Pattern CODE_FENCE = Pattern.compile("^```(?:json)?\\s*(.*?)\\s*```$", Pattern.DOTALL);
    private static final Pattern FHIR_REFERENCE = Pattern.compile(AnswerSchema.FHIR_REFERENCE_PATTERN);

    private final ObjectMapper strict = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .build();

    private final AnswerValidator answerValidator;
    private final Validator beanValidator;

    public ValidationGate(AnswerValidator answerValidator, Validator beanValidator) {
        this.answerValidator = answerValidator;
        this.beanValidator = beanValidator;
        // "true" and "1" are not booleans; ALLOW_COERCION_OF_SCALARS covers strings, this covers numbers.
        strict.coercionConfigFor(LogicalType.Boolean).setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
    }

    public Result inspectModelOutput(String rawOutput, Questionnaire questionnaire) {
        AnswerSet answers;
        try {
            answers = strict.readValue(unfence(rawOutput), AnswerSet.class);
        } catch (JsonProcessingException e) {
            return new Result(false, AnswerSet.empty(),
                    List.of(new ValidationIssue(null, "malformed-output", describe(e))));
        }
        List<ValidationIssue> issues = new ArrayList<>(check(answers, questionnaire));
        for (QuestionnaireAnswer answer : answers.answers()) {
            if (answer.evidence().isEmpty()) {
                issues.add(new ValidationIssue(answer.linkId(), "no-evidence",
                        "The model cited no chart evidence for this answer; verify it before confirming."));
            }
            for (String reference : answer.evidence()) {
                if (!FHIR_REFERENCE.matcher(reference).matches()) {
                    issues.add(new ValidationIssue(answer.linkId(), "bad-evidence",
                            "'" + reference + "' is not a FHIR reference like Observation/abc123."));
                }
            }
        }
        return new Result(true, answers, issues);
    }

    /** Structural, then semantic. Used for model output and for a clinician's confirmed answers. */
    public List<ValidationIssue> check(AnswerSet answers, Questionnaire questionnaire) {
        List<ValidationIssue> issues = new ArrayList<>();
        beanValidator.validate(answers).forEach(v -> issues.add(
                new ValidationIssue(null, "invalid", v.getPropertyPath() + " " + v.getMessage())));
        if (issues.isEmpty()) {
            issues.addAll(answerValidator.validate(questionnaire, answers));
        }
        return issues;
    }

    /**
     * Models often wrap JSON in a markdown code fence. That is transport, not
     * content, so one surrounding fence is removed; the content inside is
     * still parsed strictly.
     */
    static String unfence(String raw) {
        String trimmed = raw == null ? "" : raw.strip();
        Matcher fence = CODE_FENCE.matcher(trimmed);
        return fence.matches() ? fence.group(1) : trimmed;
    }

    /** A reviewer-readable reason, with a JSON path instead of Java class names. */
    private static String describe(JsonProcessingException e) {
        String path = e instanceof JsonMappingException m ? path(m) : "";
        String where = path.isEmpty() ? "" : " at " + path;
        if (e instanceof UnrecognizedPropertyException u) {
            return "Unexpected field '" + u.getPropertyName() + "'" + where + "; the answer schema allows no extra fields.";
        }
        if (e instanceof JsonMappingException) {
            String detail = e.getOriginalMessage().split("\n")[0];
            return "Wrong value type" + where + ": " + detail.replaceAll("`[a-z.]+\\.([A-Z]\\w*)`", "$1");
        }
        return "Output is not valid JSON: " + e.getOriginalMessage().split("\n")[0];
    }

    private static String path(JsonMappingException e) {
        StringBuilder path = new StringBuilder();
        for (JsonMappingException.Reference ref : e.getPath()) {
            if (ref.getIndex() >= 0) {
                path.append('[').append(ref.getIndex()).append(']');
            } else if (ref.getFieldName() != null) {
                path.append(path.isEmpty() ? "" : ".").append(ref.getFieldName());
            }
        }
        return path.toString();
    }
}
