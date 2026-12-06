package io.github.jordon_byers.fhirpipeline.priorauth.pas;

import ca.uhn.fhir.validation.FhirValidator;
import ca.uhn.fhir.validation.ResultSeverityEnum;
import ca.uhn.fhir.validation.SingleValidationMessage;
import java.util.List;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.springframework.stereotype.Component;

/**
 * Validates outgoing FHIR payloads against the base R4 profiles. Errors block
 * the submission; warnings (e.g. "resource should have narrative") are kept
 * for the run inspector but don't block.
 */
@Component
public class FhirPayloadValidator {

    public record Report(List<String> errors, List<String> warnings) {

        public boolean valid() {
            return errors.isEmpty();
        }
    }

    private final FhirValidator validator;

    public FhirPayloadValidator(FhirValidator validator) {
        this.validator = validator;
    }

    public Report validate(IBaseResource resource) {
        List<SingleValidationMessage> messages = validator.validateWithResult(resource).getMessages();
        return new Report(
                messages.stream().filter(FhirPayloadValidator::blocking).map(FhirPayloadValidator::describe).toList(),
                messages.stream().filter(m -> m.getSeverity() == ResultSeverityEnum.WARNING)
                        .map(FhirPayloadValidator::describe).toList());
    }

    private static boolean blocking(SingleValidationMessage m) {
        return m.getSeverity() == ResultSeverityEnum.ERROR || m.getSeverity() == ResultSeverityEnum.FATAL;
    }

    private static String describe(SingleValidationMessage m) {
        return m.getLocationString() + ": " + m.getMessage();
    }
}
