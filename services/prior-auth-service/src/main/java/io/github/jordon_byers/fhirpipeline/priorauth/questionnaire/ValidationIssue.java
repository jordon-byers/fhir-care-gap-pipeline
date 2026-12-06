package io.github.jordon_byers.fhirpipeline.priorauth.questionnaire;

/**
 * A problem with a set of answers, attached to the item it concerns.
 *
 * @param linkId the questionnaire item, or null for problems with the set as a whole
 * @param code   stable machine-readable code (see {@link AnswerValidator})
 */
public record ValidationIssue(String linkId, String code, String message) {
}
