package io.github.jordon_byers.fhirpipeline.priorauth.config;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.context.support.IValidationSupport;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.Questionnaire;

/**
 * Lets the FHIR validator resolve the payer questionnaires, so it can check a
 * QuestionnaireResponse against its Questionnaire (item link ids, answer
 * types, required items) independently of {@code AnswerValidator}.
 *
 * <p>Needed because HAPI's {@code PrePopulatedValidationSupport.addResource}
 * only keeps code systems, value sets, structure definitions and search
 * parameters, and silently drops anything else, Questionnaires included.
 */
class QuestionnaireValidationSupport implements IValidationSupport {

    private final FhirContext fhirContext;
    private final QuestionnaireRegistry questionnaires;

    QuestionnaireValidationSupport(FhirContext fhirContext, QuestionnaireRegistry questionnaires) {
        this.fhirContext = fhirContext;
        this.questionnaires = questionnaires;
    }

    @Override
    public FhirContext getFhirContext() {
        return fhirContext;
    }

    @Override
    public <T extends IBaseResource> T fetchResource(Class<T> type, String uri) {
        if (uri == null || (type != null && !type.isAssignableFrom(Questionnaire.class))) {
            return null; // not ours: the next support in the chain answers
        }
        // Canonical references may carry a version: "url|1".
        String url = uri.contains("|") ? uri.substring(0, uri.indexOf('|')) : uri;
        @SuppressWarnings("unchecked")
        T found = (T) questionnaires.find(url).orElse(null);
        return found;
    }

    @Override
    public String getName() {
        return "payer-questionnaires";
    }
}
