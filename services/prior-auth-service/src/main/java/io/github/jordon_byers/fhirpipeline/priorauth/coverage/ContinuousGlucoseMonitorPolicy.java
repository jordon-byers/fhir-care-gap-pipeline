package io.github.jordon_byers.fhirpipeline.priorauth.coverage;

import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Continuous glucose monitor. Illustrative criteria: a diabetes diagnosis and
 * current insulin therapy. Insulin is common in Synthea's diabetes module, so
 * this policy approves different patients than the GLP-1 policy does, which
 * gives the pre-fill step different chart facts to find.
 */
@Component
public class ContinuousGlucoseMonitorPolicy implements CoveragePolicy {

    public static final String QUESTIONNAIRE =
            "https://github.com/jordon-byers/fhir-care-gap-pipeline/Questionnaire/cgm";

    private static final OrderableService SERVICE =
            new OrderableService("cgm", "Continuous glucose monitor", "professional");

    @Override
    public OrderableService service() {
        return SERVICE;
    }

    @Override
    public CoverageCard coverage() {
        return CoverageCard.priorAuth(
                "Prior authorization required",
                "Continuous glucose monitors require documentation of diabetes and current insulin therapy.",
                QUESTIONNAIRE);
    }

    @Override
    public AdjudicationDecision adjudicate(AnswerSet answers, LocalDate requestDate) {
        List<String> missing = CoveragePolicy.missing(answers, "diabetes-diagnosis", "insulin-therapy");
        if (!missing.isEmpty()) {
            return CoveragePolicy.pendForMissing(missing);
        }
        if (!answers.booleanValue("diabetes-diagnosis").orElseThrow()) {
            return AdjudicationDecision.denied("Coverage criteria not met: a diagnosis of diabetes mellitus is required.");
        }
        if (!answers.booleanValue("insulin-therapy").orElseThrow()) {
            return AdjudicationDecision.denied("Coverage criteria not met: current insulin therapy is required.");
        }
        return AdjudicationDecision.approved("Criteria met: diabetes with current insulin therapy.");
    }
}
