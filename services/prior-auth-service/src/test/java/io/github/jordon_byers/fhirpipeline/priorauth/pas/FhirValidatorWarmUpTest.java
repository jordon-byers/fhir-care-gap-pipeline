package io.github.jordon_byers.fhirpipeline.priorauth.pas;

import static org.assertj.core.api.Assertions.assertThat;

import ca.uhn.fhir.context.FhirContext;
import io.github.jordon_byers.fhirpipeline.priorauth.config.FhirConfig;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.ContinuousGlucoseMonitorPolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoveragePolicies;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.ScreeningColonoscopyPolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Claim;
import org.junit.jupiter.api.Test;

class FhirValidatorWarmUpTest {

    static final FhirContext FHIR = FhirContext.forR4();
    static final QuestionnaireRegistry QUESTIONNAIRES = new QuestionnaireRegistry(FHIR);

    @Test
    void validatesOneRealPasBundleForAServiceThatNeedsPriorAuth() {
        List<IBaseResource> validated = new ArrayList<>();
        FhirPayloadValidator recording = new FhirPayloadValidator(new FhirConfig().fhirValidator(FHIR, QUESTIONNAIRES)) {
            @Override
            public Report validate(IBaseResource resource) {
                validated.add(resource);
                return super.validate(resource);
            }
        };
        // The no-PA service first, to show it is skipped.
        CoveragePolicies policies = new CoveragePolicies(
                List.of(new ScreeningColonoscopyPolicy(), new ContinuousGlucoseMonitorPolicy()), QUESTIONNAIRES);

        new FhirValidatorWarmUp(policies, QUESTIONNAIRES, new PasBundleBuilder(), recording, Clock.systemUTC())
                .afterSingletonsInstantiated();

        assertThat(validated).singleElement().isInstanceOfSatisfying(Bundle.class,
                bundle -> assertThat(bundle.getEntryFirstRep().getResource()).isInstanceOf(Claim.class));
    }
}
