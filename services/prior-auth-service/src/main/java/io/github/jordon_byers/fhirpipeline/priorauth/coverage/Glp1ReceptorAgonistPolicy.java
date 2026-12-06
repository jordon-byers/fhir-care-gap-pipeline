package io.github.jordon_byers.fhirpipeline.priorauth.coverage;

import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * GLP-1 receptor agonist for type 2 diabetes. Illustrative criteria, checked
 * in this order so the first unmet rule is the reason given:
 *
 * <ol>
 *   <li>Required documentation present, else PENDED.</li>
 *   <li>Type 2 diabetes diagnosis, else DENIED.</li>
 *   <li>Step therapy: metformin prescribed first, else DENIED.</li>
 *   <li>An HbA1c result within {@value #HBA1C_MAX_AGE_DAYS} days, else PENDED.</li>
 * </ol>
 *
 * <p>There is deliberately no HbA1c threshold: Synthea's diabetics are well
 * controlled (no result at or above 7% in a 30-patient sample), so a
 * threshold rule would deny everyone and the demo could never approve.
 */
@Component
public class Glp1ReceptorAgonistPolicy implements CoveragePolicy {

    public static final String QUESTIONNAIRE =
            "https://github.com/jordon-byers/fhir-care-gap-pipeline/Questionnaire/glp1-ra";
    static final int HBA1C_MAX_AGE_DAYS = 180;

    private static final OrderableService SERVICE =
            new OrderableService("glp1-ra", "GLP-1 receptor agonist (type 2 diabetes)", "pharmacy");

    @Override
    public OrderableService service() {
        return SERVICE;
    }

    @Override
    public CoverageCard coverage() {
        return CoverageCard.priorAuth(
                "Prior authorization required",
                "GLP-1 receptor agonists require documentation of type 2 diabetes, a prior metformin trial, "
                        + "and an HbA1c result from the last " + HBA1C_MAX_AGE_DAYS + " days.",
                QUESTIONNAIRE);
    }

    @Override
    public AdjudicationDecision adjudicate(AnswerSet answers, LocalDate requestDate) {
        List<String> missing = CoveragePolicy.missing(answers,
                "t2dm-diagnosis", "metformin-trial", "latest-hba1c", "latest-hba1c-date");
        if (!missing.isEmpty()) {
            return CoveragePolicy.pendForMissing(missing);
        }
        if (!answers.booleanValue("t2dm-diagnosis").orElseThrow()) {
            return AdjudicationDecision.denied(
                    "Coverage criteria not met: a diagnosis of type 2 diabetes mellitus is required.");
        }
        if (!answers.booleanValue("metformin-trial").orElseThrow()) {
            return AdjudicationDecision.denied(
                    "Step therapy not met: metformin must be tried before a GLP-1 receptor agonist.");
        }
        LocalDate hba1cDate = answers.dateValue("latest-hba1c-date").orElseThrow();
        if (hba1cDate.isAfter(requestDate)) {
            return AdjudicationDecision.pended(List.of("The HbA1c result is dated after the request date."));
        }
        if (hba1cDate.isBefore(requestDate.minusDays(HBA1C_MAX_AGE_DAYS))) {
            return AdjudicationDecision.pended(List.of(
                    "The most recent HbA1c result is older than " + HBA1C_MAX_AGE_DAYS
                            + " days; submit a current result."));
        }
        return AdjudicationDecision.approved(
                "Criteria met: type 2 diabetes, prior metformin trial, and a current HbA1c result.");
    }
}
