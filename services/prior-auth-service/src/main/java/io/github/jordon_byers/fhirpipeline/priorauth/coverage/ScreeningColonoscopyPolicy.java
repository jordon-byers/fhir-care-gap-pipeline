package io.github.jordon_byers.fhirpipeline.priorauth.coverage;

import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/**
 * Screening colonoscopy: preventive care covered without prior authorization.
 * Exists to exercise the short path through the workflow (CRD says no prior
 * auth needed, the run ends) and ties back to the pipeline's colorectal
 * screening measure.
 */
@Component
public class ScreeningColonoscopyPolicy implements CoveragePolicy {

    private static final OrderableService SERVICE =
            new OrderableService("screening-colonoscopy", "Screening colonoscopy", "professional");

    @Override
    public OrderableService service() {
        return SERVICE;
    }

    @Override
    public CoverageCard coverage() {
        return CoverageCard.noPriorAuth(
                "No prior authorization required",
                "Preventive colorectal cancer screening is covered without prior authorization.");
    }

    @Override
    public AdjudicationDecision adjudicate(AnswerSet answers, LocalDate requestDate) {
        throw new UnsupportedOperationException("Screening colonoscopy does not require prior authorization");
    }
}
