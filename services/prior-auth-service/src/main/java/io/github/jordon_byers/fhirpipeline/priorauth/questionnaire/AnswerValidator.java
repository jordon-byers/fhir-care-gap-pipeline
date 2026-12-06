package io.github.jordon_byers.fhirpipeline.priorauth.questionnaire;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.hl7.fhir.r4.model.Questionnaire;
import org.hl7.fhir.r4.model.Questionnaire.QuestionnaireItemComponent;
import org.springframework.stereotype.Component;

/**
 * Semantic validation of answers against the questionnaire they answer. Bean
 * Validation on {@link QuestionnaireAnswer} checks the shape; this checks the
 * meaning, the same way for a clinician's input and a model's output:
 *
 * <ul>
 *   <li>{@code unknown-item}: the link id isn't in the questionnaire</li>
 *   <li>{@code duplicate-answer}: the same item answered twice</li>
 *   <li>{@code value-count}: not exactly one value field set</li>
 *   <li>{@code wrong-type}: the value doesn't match the item's type</li>
 *   <li>{@code missing-required}: a required item has no answer</li>
 * </ul>
 */
@Component
public class AnswerValidator {

    public List<ValidationIssue> validate(Questionnaire questionnaire, AnswerSet answers) {
        Map<String, QuestionnaireItemComponent> items = questionnaire.getItem().stream()
                .collect(Collectors.toMap(QuestionnaireItemComponent::getLinkId, Function.identity()));
        List<ValidationIssue> issues = new ArrayList<>();
        Set<String> answered = new HashSet<>();

        for (QuestionnaireAnswer answer : answers.answers()) {
            QuestionnaireItemComponent item = items.get(answer.linkId());
            if (item == null) {
                issues.add(new ValidationIssue(answer.linkId(), "unknown-item",
                        "No question with link id '" + answer.linkId() + "'"));
                continue;
            }
            if (!answered.add(answer.linkId())) {
                issues.add(new ValidationIssue(answer.linkId(), "duplicate-answer", "Answered more than once"));
                continue;
            }
            if (answer.valueCount() != 1) {
                issues.add(new ValidationIssue(answer.linkId(), "value-count",
                        "Expected exactly one value, found " + answer.valueCount()));
                continue;
            }
            if (!matchesType(item, answer)) {
                issues.add(new ValidationIssue(answer.linkId(), "wrong-type",
                        "Expected a " + item.getType().toCode() + " value"));
            }
        }

        for (QuestionnaireItemComponent item : questionnaire.getItem()) {
            if (item.getRequired() && !answered.contains(item.getLinkId())) {
                issues.add(new ValidationIssue(item.getLinkId(), "missing-required", "Required: " + item.getText()));
            }
        }
        return issues;
    }

    private static boolean matchesType(QuestionnaireItemComponent item, QuestionnaireAnswer answer) {
        return switch (item.getType()) {
            case BOOLEAN -> answer.valueBoolean() != null;
            case DECIMAL -> answer.valueDecimal() != null;
            case DATE -> answer.valueDate() != null;
            case STRING -> answer.valueString() != null;
            default -> false; // the registry rejects other types at startup
        };
    }
}
