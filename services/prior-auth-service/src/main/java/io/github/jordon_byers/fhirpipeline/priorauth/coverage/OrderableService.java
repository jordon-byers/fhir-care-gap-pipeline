package io.github.jordon_byers.fhirpipeline.priorauth.coverage;

/**
 * Something a clinician can order and a payer may require prior authorization
 * for. Codes live in a project-local code system: real plans use CPT, HCPCS
 * or RxNorm, but this workbench is illustrative and must not imply real codes.
 */
public record OrderableService(String code, String display, String claimType) {

    public static final String CODE_SYSTEM =
            "https://github.com/jordon-byers/fhir-care-gap-pipeline/CodeSystem/pa-orderable";
}
