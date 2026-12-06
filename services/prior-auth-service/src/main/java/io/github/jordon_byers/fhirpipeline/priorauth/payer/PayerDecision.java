package io.github.jordon_byers.fhirpipeline.priorauth.payer;

import ca.uhn.fhir.context.FhirContext;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.AdjudicationDecision.Outcome;
import java.util.List;
import java.util.Locale;
import org.hl7.fhir.r4.model.ClaimResponse;
import org.hl7.fhir.r4.model.CodeType;
import org.hl7.fhir.r4.model.Extension;

/**
 * What the submitter learns from a ClaimResponse, read back from the FHIR
 * payload rather than from the payer's Java objects.
 *
 * @param authorizationNumber the payer's preAuthRef; null unless approved
 * @param claimResponseJson   the raw response, kept for the run inspector
 */
public record PayerDecision(Outcome outcome, List<String> reasons, String authorizationNumber,
        String claimResponseJson) {

    /**
     * Carries the decision on the ClaimResponse, after the role the Da Vinci
     * PAS guide's reviewAction extension plays. Project-local URL because
     * this workbench doesn't implement the PAS profiles.
     */
    public static final String REVIEW_ACTION_URL =
            "https://github.com/jordon-byers/fhir-care-gap-pipeline/StructureDefinition/review-action";

    public PayerDecision {
        reasons = List.copyOf(reasons);
    }

    public static PayerDecision read(FhirContext fhir, String claimResponseJson) {
        ClaimResponse response = fhir.newJsonParser().parseResource(ClaimResponse.class, claimResponseJson);
        Extension action = response.getExtensionByUrl(REVIEW_ACTION_URL);
        if (action == null || !(action.getValue() instanceof CodeType code)) {
            throw new PayerRejectedException("ClaimResponse carries no review action");
        }
        return new PayerDecision(
                Outcome.valueOf(code.getValue().toUpperCase(Locale.ROOT)),
                response.getProcessNote().stream().map(ClaimResponse.NoteComponent::getText).toList(),
                response.hasPreAuthRef() ? response.getPreAuthRef() : null,
                claimResponseJson);
    }
}
