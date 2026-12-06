package io.github.jordon_byers.fhirpipeline.priorauth.coverage;

import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/**
 * The payer's coverage rules for one orderable service: the CRD answer (does
 * it need prior auth, and which questionnaire documents it) and the
 * adjudication rules applied to the completed questionnaire.
 *
 * <p>Deterministic Java on purpose. A production payer would use a rules
 * engine (DMN, Drools) maintained by policy analysts; the contract is the
 * same: answers in, decision with reasons out, no model involved.
 */
public interface CoveragePolicy {

    OrderableService service();

    CoverageCard coverage();

    /**
     * Decides a submitted request. The payer re-checks required answers itself
     * rather than trusting the submitter's validation.
     *
     * @throws UnsupportedOperationException for services that need no prior auth
     */
    AdjudicationDecision adjudicate(AnswerSet answers, LocalDate requestDate);

    /** Link ids among {@code linkIds} that have no answer value. */
    static List<String> missing(AnswerSet answers, String... linkIds) {
        return Arrays.stream(linkIds)
                .filter(id -> answers.find(id).map(a -> a.valueBoolean() == null && a.valueDecimal() == null
                        && a.valueDate() == null && a.valueString() == null).orElse(true))
                .toList();
    }

    static AdjudicationDecision pendForMissing(List<String> missing) {
        return AdjudicationDecision.pended(
                List.of("Missing documentation: " + String.join(", ", missing) + "."));
    }
}
