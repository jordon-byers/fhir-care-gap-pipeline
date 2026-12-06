package io.github.jordon_byers.fhirpipeline.priorauth.payer;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.parser.DataFormatException;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.AdjudicationDecision;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.AdjudicationDecision.Outcome;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoveragePolicies;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoveragePolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.pas.PasBundleBuilder;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireAnswer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Claim;
import org.hl7.fhir.r4.model.ClaimResponse;
import org.hl7.fhir.r4.model.CodeType;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.Period;
import org.hl7.fhir.r4.model.QuestionnaireResponse;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;
import org.hl7.fhir.r4.model.Type;
import org.springframework.stereotype.Component;

/**
 * A stand-in payer adjudication engine. It sees only the FHIR JSON a real
 * payer would receive: it parses the PAS bundle, finds the Claim and its
 * QuestionnaireResponse, applies the coverage policy for the requested
 * service, and answers with a ClaimResponse. Decisions are entirely
 * rule-based (see {@link CoveragePolicy}).
 */
@Component
public class MockPayer implements PayerClient {

    static final Duration AUTHORIZATION_VALIDITY = Duration.ofDays(365);

    private final FhirContext fhir;
    private final CoveragePolicies policies;
    private final Clock clock;

    public MockPayer(FhirContext fhir, CoveragePolicies policies, Clock clock) {
        this.fhir = fhir;
        this.policies = policies;
        this.clock = clock;
    }

    @Override
    public String submit(String pasBundleJson) {
        Bundle bundle;
        try {
            bundle = fhir.newJsonParser().parseResource(Bundle.class, pasBundleJson);
        } catch (DataFormatException e) {
            throw new PayerRejectedException("Submission is not a FHIR Bundle: " + e.getMessage());
        }
        Claim claim = first(bundle, Claim.class)
                .orElseThrow(() -> new PayerRejectedException("Submission contains no Claim"));
        if (claim.getUse() != Claim.Use.PREAUTHORIZATION) {
            throw new PayerRejectedException("Claim.use must be preauthorization");
        }
        Patient patient = first(bundle, Patient.class)
                .orElseThrow(() -> new PayerRejectedException("Submission contains no Patient"));
        QuestionnaireResponse documentation = resolve(bundle, claim.getSupportingInfoFirstRep().getValueReference())
                .filter(QuestionnaireResponse.class::isInstance)
                .map(QuestionnaireResponse.class::cast)
                .orElseThrow(() -> new PayerRejectedException("Claim references no QuestionnaireResponse"));
        String serviceCode = claim.getItemFirstRep().getProductOrService().getCodingFirstRep().getCode();
        CoveragePolicy policy = policies.find(serviceCode)
                .orElseThrow(() -> new PayerRejectedException("No coverage policy for service " + serviceCode));
        if (!policy.coverage().priorAuthRequired()) {
            throw new PayerRejectedException(policy.service().display() + " does not require prior authorization");
        }

        LocalDate requestDate = claim.getCreated().toInstant().atZone(ZoneOffset.UTC).toLocalDate();
        AdjudicationDecision decision = policy.adjudicate(answers(documentation), requestDate);
        return fhir.newJsonParser().encodeResourceToString(claimResponse(claim, patient, decision));
    }

    private ClaimResponse claimResponse(Claim claim, Patient patient, AdjudicationDecision decision) {
        Instant now = clock.instant();
        ClaimResponse response = new ClaimResponse();
        response.setStatus(ClaimResponse.ClaimResponseStatus.ACTIVE);
        response.setType(claim.getType());
        response.setUse(ClaimResponse.Use.PREAUTHORIZATION);
        response.setPatient(new Reference("Patient/" + patient.getIdElement().getIdPart()));
        response.setCreated(Date.from(now));
        response.setInsurer(new Reference().setDisplay(PasBundleBuilder.PAYER_NAME));
        response.setRequest(new Reference().setIdentifier(claim.getIdentifierFirstRep()));
        response.setOutcome(decision.outcome() == Outcome.PENDED
                ? ClaimResponse.RemittanceOutcome.QUEUED
                : ClaimResponse.RemittanceOutcome.COMPLETE);
        response.setDisposition(switch (decision.outcome()) {
            case APPROVED -> "Prior authorization approved";
            case DENIED -> "Prior authorization denied";
            case PENDED -> "Pended: additional information required";
        });
        response.addExtension(PayerDecision.REVIEW_ACTION_URL,
                new CodeType(decision.outcome().name().toLowerCase(Locale.ROOT)));
        if (decision.outcome() == Outcome.APPROVED) {
            response.setPreAuthRef(authorizationNumber(claim));
            response.setPreAuthPeriod(new Period()
                    .setStart(Date.from(now))
                    .setEnd(Date.from(now.plus(AUTHORIZATION_VALIDITY))));
        }
        int n = 1;
        for (String reason : decision.reasons()) {
            response.addProcessNote().setNumber(n++).setText(reason);
        }
        return response;
    }

    /** Derived from the request identifier, so resubmitting the same request gets the same number. */
    private static String authorizationNumber(Claim claim) {
        String key = claim.getIdentifierFirstRep().getSystem() + "|" + claim.getIdentifierFirstRep().getValue();
        return "PA-" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8))
                .toString().substring(0, 8).toUpperCase(Locale.ROOT);
    }

    private static AnswerSet answers(QuestionnaireResponse documentation) {
        List<QuestionnaireAnswer> answers = new ArrayList<>();
        for (QuestionnaireResponse.QuestionnaireResponseItemComponent item : documentation.getItem()) {
            if (!item.hasAnswer()) continue;
            Type value = item.getAnswerFirstRep().getValue();
            String id = item.getLinkId();
            switch (value.fhirType()) {
                case "boolean" -> answers.add(QuestionnaireAnswer.ofBoolean(id, item.getAnswerFirstRep().getValueBooleanType().booleanValue()));
                case "decimal" -> answers.add(QuestionnaireAnswer.ofDecimal(id, item.getAnswerFirstRep().getValueDecimalType().getValue()));
                case "date" -> answers.add(QuestionnaireAnswer.ofDate(id, LocalDate.parse(item.getAnswerFirstRep().getValueDateType().getValueAsString())));
                case "string" -> answers.add(QuestionnaireAnswer.ofString(id, item.getAnswerFirstRep().getValueStringType().getValue()));
                default -> { } // unsupported answer types are treated as unanswered
            }
        }
        return new AnswerSet(answers);
    }

    private static <T extends Resource> Optional<T> first(Bundle bundle, Class<T> type) {
        return bundle.getEntry().stream()
                .map(Bundle.BundleEntryComponent::getResource)
                .filter(type::isInstance)
                .map(type::cast)
                .findFirst();
    }

    private static Optional<Resource> resolve(Bundle bundle, Reference reference) {
        return bundle.getEntry().stream()
                .filter(e -> e.getFullUrl().equals(reference.getReference()))
                .map(Bundle.BundleEntryComponent::getResource)
                .findFirst();
    }
}
