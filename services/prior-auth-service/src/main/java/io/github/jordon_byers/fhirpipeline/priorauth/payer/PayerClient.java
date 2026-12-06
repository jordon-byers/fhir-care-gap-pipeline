package io.github.jordon_byers.fhirpipeline.priorauth.payer;

/**
 * The boundary to the payer. The contract is FHIR JSON in both directions: a
 * PAS submission Bundle out, a ClaimResponse back. Today the only
 * implementation is {@link MockPayer}, in-process; a real payer endpoint
 * ({@code Claim/$submit}) would be another implementation of this interface.
 */
public interface PayerClient {

    /**
     * @return the payer's ClaimResponse as FHIR JSON
     * @throws PayerRejectedException if the payer cannot process the submission at all
     */
    String submit(String pasBundleJson);
}
