package io.github.jordon_byers.fhirpipeline.priorauth.questionnaire;

import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofBoolean;
import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofDate;
import static io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer.ofDecimal;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.uhn.fhir.context.FhirContext;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.Glp1ReceptorAgonistPolicy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.hl7.fhir.r4.model.Questionnaire;
import org.junit.jupiter.api.Test;

class AnswerValidatorTest {

    private static final QuestionnaireRegistry REGISTRY = new QuestionnaireRegistry(FhirContext.forR4());
    private static final Questionnaire GLP1 = REGISTRY.get(Glp1ReceptorAgonistPolicy.QUESTIONNAIRE);

    private final AnswerValidator validator = new AnswerValidator();

    private static List<QuestionnaireAnswer> complete() {
        return List.of(
                ofBoolean("t2dm-diagnosis", true),
                ofBoolean("metformin-trial", true),
                ofDecimal("latest-hba1c", new BigDecimal("6.1")),
                ofDate("latest-hba1c-date", LocalDate.of(2026, 10, 1)));
    }

    private List<String> codes(List<QuestionnaireAnswer> answers) {
        return validator.validate(GLP1, new AnswerSet(answers)).stream().map(ValidationIssue::code).toList();
    }

    @Test
    void registryLoadsBothQuestionnairesAsFlatItems() {
        assertThat(REGISTRY.urls()).hasSize(2);
        assertThat(REGISTRY.questions(Glp1ReceptorAgonistPolicy.QUESTIONNAIRE))
                .extracting(QuestionnaireRegistry.Question::linkId)
                .containsExactly("t2dm-diagnosis", "metformin-trial", "latest-hba1c", "latest-hba1c-date");
        assertThatThrownBy(() -> REGISTRY.get("https://example.org/nope")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void completeCorrectlyTypedAnswersHaveNoIssues() {
        assertThat(codes(complete())).isEmpty();
    }

    @Test
    void reportsEveryMissingRequiredItem() {
        assertThat(codes(List.of(ofBoolean("t2dm-diagnosis", true))))
                .containsExactly("missing-required", "missing-required", "missing-required");
    }

    @Test
    void rejectsUnknownItemsWithoutCrashing() {
        List<QuestionnaireAnswer> answers = new java.util.ArrayList<>(complete());
        answers.add(ofBoolean("patient-is-nice", true));
        assertThat(codes(answers)).containsExactly("unknown-item");
    }

    @Test
    void rejectsValuesOfTheWrongType() {
        List<QuestionnaireAnswer> answers = new java.util.ArrayList<>(complete());
        answers.set(2, QuestionnaireAnswer.ofString("latest-hba1c", "about six"));
        assertThat(codes(answers)).containsExactly("wrong-type");
    }

    @Test
    void rejectsAnswersWithNoValueOrSeveral() {
        List<QuestionnaireAnswer> answers = new java.util.ArrayList<>(complete());
        answers.set(0, new QuestionnaireAnswer("t2dm-diagnosis", true, BigDecimal.ONE, null, null, null, null));
        answers.set(1, new QuestionnaireAnswer("metformin-trial", null, null, null, null, null, null));
        assertThat(codes(answers)).containsExactly("value-count", "value-count");
    }

    @Test
    void rejectsDuplicateAnswers() {
        List<QuestionnaireAnswer> answers = new java.util.ArrayList<>(complete());
        answers.add(ofBoolean("t2dm-diagnosis", false));
        assertThat(codes(answers)).containsExactly("duplicate-answer");
    }
}
