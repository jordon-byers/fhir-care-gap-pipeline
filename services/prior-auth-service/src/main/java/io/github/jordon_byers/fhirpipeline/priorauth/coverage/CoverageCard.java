package io.github.jordon_byers.fhirpipeline.priorauth.coverage;

/**
 * The CRD answer for one order, shaped after a CDS Hooks card: a one-line
 * summary, supporting detail, and (when prior auth is required) the payer
 * questionnaire that documents it.
 *
 * @param questionnaireUrl canonical URL of the DTR questionnaire; null when no prior auth is needed
 */
public record CoverageCard(boolean priorAuthRequired, String summary, String detail, String questionnaireUrl) {

    public static CoverageCard noPriorAuth(String summary, String detail) {
        return new CoverageCard(false, summary, detail, null);
    }

    public static CoverageCard priorAuth(String summary, String detail, String questionnaireUrl) {
        return new CoverageCard(true, summary, detail, questionnaireUrl);
    }
}
