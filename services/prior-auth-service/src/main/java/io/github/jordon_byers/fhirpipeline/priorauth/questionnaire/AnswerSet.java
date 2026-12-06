package io.github.jordon_byers.fhirpipeline.priorauth.questionnaire;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** All answers for one questionnaire, with typed lookup by link id. */
public record AnswerSet(@NotNull @Valid List<QuestionnaireAnswer> answers) {

    public AnswerSet {
        answers = answers == null ? List.of() : List.copyOf(answers);
    }

    public static AnswerSet empty() {
        return new AnswerSet(List.of());
    }

    public Optional<QuestionnaireAnswer> find(String linkId) {
        return answers.stream().filter(a -> a.linkId().equals(linkId)).findFirst();
    }

    public Optional<Boolean> booleanValue(String linkId) {
        return find(linkId).map(QuestionnaireAnswer::valueBoolean);
    }

    public Optional<BigDecimal> decimalValue(String linkId) {
        return find(linkId).map(QuestionnaireAnswer::valueDecimal);
    }

    public Optional<LocalDate> dateValue(String linkId) {
        return find(linkId).map(QuestionnaireAnswer::valueDate);
    }
}
