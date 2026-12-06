package io.github.jordon_byers.fhirpipeline.priorauth.coverage;

import java.util.List;

/**
 * A payer decision with its reasons. Reasons come from rules, never from a
 * model: CMS-0057-F requires a specific reason for every denial.
 */
public record AdjudicationDecision(Outcome outcome, List<String> reasons) {

    public enum Outcome { APPROVED, DENIED, PENDED }

    public AdjudicationDecision {
        reasons = List.copyOf(reasons);
    }

    public static AdjudicationDecision approved(String reason) {
        return new AdjudicationDecision(Outcome.APPROVED, List.of(reason));
    }

    public static AdjudicationDecision denied(String reason) {
        return new AdjudicationDecision(Outcome.DENIED, List.of(reason));
    }

    public static AdjudicationDecision pended(List<String> reasons) {
        return new AdjudicationDecision(Outcome.PENDED, reasons);
    }
}
