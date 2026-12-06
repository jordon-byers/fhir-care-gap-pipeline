package io.github.jordon_byers.fhirpipeline.priorauth.config;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.context.support.DefaultProfileValidationSupport;
import ca.uhn.fhir.validation.FhirValidator;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import java.time.Clock;
import org.hl7.fhir.common.hapi.validation.support.CommonCodeSystemsTerminologyService;
import org.hl7.fhir.common.hapi.validation.support.InMemoryTerminologyServerValidationSupport;
import org.hl7.fhir.common.hapi.validation.support.SnapshotGeneratingValidationSupport;
import org.hl7.fhir.common.hapi.validation.support.ValidationSupportChain;
import org.hl7.fhir.common.hapi.validation.validator.FhirInstanceValidator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FhirConfig {

    /** One per application: building it introspects the whole R4 model. Thread-safe. */
    @Bean
    public FhirContext fhirContext() {
        return FhirContext.forR4();
    }

    /**
     * Validates against the base R4 StructureDefinitions (cardinality, types,
     * required bindings to FHIR's own code systems). Unlike ingestion, which
     * deliberately only parses (ARCHITECTURE.md §2.5), outgoing prior-auth
     * submissions are low-volume and leave the system, so they get the full
     * check. Building the chain loads the core profiles: a few seconds at
     * startup, paid once.
     */
    @Bean
    public FhirValidator fhirValidator(FhirContext fhirContext, QuestionnaireRegistry questionnaires) {
        // The payer questionnaires are resolvable so the validator can check
        // each outgoing QuestionnaireResponse against its Questionnaire: a
        // second, independent check of the answers, beside AnswerValidator.
        ValidationSupportChain support = new ValidationSupportChain(
                new QuestionnaireValidationSupport(fhirContext, questionnaires),
                new DefaultProfileValidationSupport(fhirContext),
                new CommonCodeSystemsTerminologyService(fhirContext),
                new InMemoryTerminologyServerValidationSupport(fhirContext),
                new SnapshotGeneratingValidationSupport(fhirContext));
        FhirValidator validator = fhirContext.newValidator();
        validator.registerValidatorModule(new FhirInstanceValidator(support));
        return validator;
    }

    /** Injected so date-based coverage rules are testable at a fixed "today". */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
