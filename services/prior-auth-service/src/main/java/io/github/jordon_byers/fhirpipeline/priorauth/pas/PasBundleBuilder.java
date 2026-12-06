package io.github.jordon_byers.fhirpipeline.priorauth.pas;

import io.github.jordon_byers.fhirpipeline.priorauth.coverage.OrderableService;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.hl7.fhir.r4.model.BooleanType;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Claim;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.Coverage;
import org.hl7.fhir.r4.model.DateType;
import org.hl7.fhir.r4.model.DecimalType;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Organization;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.Questionnaire;
import org.hl7.fhir.r4.model.QuestionnaireResponse;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;
import org.hl7.fhir.r4.model.StringType;
import org.hl7.fhir.r4.model.Type;
import org.springframework.stereotype.Component;

/**
 * Builds the PAS submission: a {@code collection} Bundle whose first entry is
 * a {@code Claim} with {@code use = preauthorization}, followed by everything
 * it references (patient, coverage, payer and provider organizations, and the
 * completed DTR {@code QuestionnaireResponse}). Shaped after the Da Vinci PAS
 * guide, simplified: no X12 mapping and no PAS profiles.
 *
 * <p>Entry ids are name-based UUIDs derived from the run id, so rebuilding a
 * run's submission produces the same bundle: the same idempotency contract
 * the rest of the pipeline follows.
 */
@Component
public class PasBundleBuilder {

    public static final String REQUEST_ID_SYSTEM =
            "https://github.com/jordon-byers/fhir-care-gap-pipeline/NamingSystem/pa-request";
    public static final String PAYER_NAME = "Synthetic Health Plan";
    static final String PROVIDER_NAME = "Synthetic Primary Care Clinic";

    public Bundle build(String runId, String patientId, OrderableService service, Questionnaire questionnaire,
            AnswerSet answers, Instant created) {
        Bundle bundle = new Bundle();
        bundle.setType(Bundle.BundleType.COLLECTION);
        bundle.setIdentifier(new Identifier().setSystem(REQUEST_ID_SYSTEM).setValue(runId));
        bundle.setTimestamp(Date.from(created));

        Patient patient = new Patient();
        patient.setId(patientId);
        String patientUrl = fullUrl(runId, "patient");

        Organization payer = new Organization().setName(PAYER_NAME).setActive(true);
        String payerUrl = fullUrl(runId, "payer");

        Organization provider = new Organization().setName(PROVIDER_NAME).setActive(true);
        String providerUrl = fullUrl(runId, "provider");

        Coverage coverage = new Coverage();
        coverage.setStatus(Coverage.CoverageStatus.ACTIVE);
        coverage.setBeneficiary(new Reference(patientUrl));
        coverage.addPayor(new Reference(payerUrl));
        String coverageUrl = fullUrl(runId, "coverage");

        QuestionnaireResponse response = questionnaireResponse(questionnaire, answers, patientUrl, created);
        String responseUrl = fullUrl(runId, "questionnaire-response");

        Claim claim = new Claim();
        claim.addIdentifier().setSystem(REQUEST_ID_SYSTEM).setValue(runId);
        claim.setStatus(Claim.ClaimStatus.ACTIVE);
        claim.setType(new CodeableConcept(new Coding(
                "http://terminology.hl7.org/CodeSystem/claim-type", service.claimType(), null)));
        claim.setUse(Claim.Use.PREAUTHORIZATION);
        claim.setPatient(new Reference(patientUrl));
        claim.setCreated(Date.from(created));
        claim.setProvider(new Reference(providerUrl));
        claim.setPriority(new CodeableConcept(new Coding(
                "http://terminology.hl7.org/CodeSystem/processpriority", "normal", null)));
        claim.addInsurance().setSequence(1).setFocal(true).setCoverage(new Reference(coverageUrl));
        claim.addSupportingInfo()
                .setSequence(1)
                .setCategory(new CodeableConcept(new Coding(
                        "http://terminology.hl7.org/CodeSystem/claiminformationcategory", "info", null)))
                .setValue(new Reference(responseUrl));
        claim.addItem()
                .setSequence(1)
                .addInformationSequence(1)
                .setProductOrService(new CodeableConcept(
                        new Coding(OrderableService.CODE_SYSTEM, service.code(), service.display())));

        add(bundle, fullUrl(runId, "claim"), claim);
        add(bundle, patientUrl, patient);
        add(bundle, coverageUrl, coverage);
        add(bundle, payerUrl, payer);
        add(bundle, providerUrl, provider);
        add(bundle, responseUrl, response);
        return bundle;
    }

    private static QuestionnaireResponse questionnaireResponse(Questionnaire questionnaire, AnswerSet answers,
            String patientUrl, Instant created) {
        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setQuestionnaire(questionnaire.getUrl() + "|" + questionnaire.getVersion());
        response.setStatus(QuestionnaireResponse.QuestionnaireResponseStatus.COMPLETED);
        response.setSubject(new Reference(patientUrl));
        response.setAuthored(Date.from(created));
        for (Questionnaire.QuestionnaireItemComponent item : questionnaire.getItem()) {
            answers.find(item.getLinkId()).map(PasBundleBuilder::fhirValue).ifPresent(value ->
                    response.addItem().setLinkId(item.getLinkId()).setText(item.getText()).addAnswer().setValue(value));
        }
        return response;
    }

    private static Type fhirValue(QuestionnaireAnswer answer) {
        if (answer.valueBoolean() != null) return new BooleanType(answer.valueBoolean());
        if (answer.valueDecimal() != null) return new DecimalType(answer.valueDecimal());
        if (answer.valueDate() != null) return new DateType(answer.valueDate().toString());
        if (answer.valueString() != null) return new StringType(answer.valueString());
        return null;
    }

    private static void add(Bundle bundle, String fullUrl, Resource resource) {
        bundle.addEntry().setFullUrl(fullUrl).setResource(resource);
    }

    private static String fullUrl(String runId, String role) {
        return "urn:uuid:" + UUID.nameUUIDFromBytes((runId + ":" + role).getBytes(StandardCharsets.UTF_8));
    }
}
