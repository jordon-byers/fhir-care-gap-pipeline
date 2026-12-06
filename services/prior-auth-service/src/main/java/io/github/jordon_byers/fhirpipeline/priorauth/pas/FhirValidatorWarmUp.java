package io.github.jordon_byers.fhirpipeline.priorauth.pas;

import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoveragePolicies;
import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoveragePolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * Validates one representative PAS bundle at startup. HAPI loads the R4
 * profiles and terminology on first use, which traces showed costing the
 * first submission about 3.5 s (later ones take about 70 ms). Doing it here,
 * before the web server opens its port, puts that cost on startup, where
 * Cloud Run's startup probe absorbs it, instead of on the first clinician
 * after every cold start.
 */
@Component
public class FhirValidatorWarmUp implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(FhirValidatorWarmUp.class);

    private final CoveragePolicies policies;
    private final QuestionnaireRegistry questionnaires;
    private final PasBundleBuilder builder;
    private final FhirPayloadValidator validator;
    private final Clock clock;

    public FhirValidatorWarmUp(CoveragePolicies policies, QuestionnaireRegistry questionnaires,
            PasBundleBuilder builder, FhirPayloadValidator validator, Clock clock) {
        this.policies = policies;
        this.questionnaires = questionnaires;
        this.builder = builder;
        this.validator = validator;
        this.clock = clock;
    }

    @Override
    public void afterSingletonsInstantiated() {
        policies.all().stream()
                .filter(p -> p.coverage().priorAuthRequired())
                .findFirst()
                .ifPresent(this::warmUp);
    }

    private void warmUp(CoveragePolicy policy) {
        long started = System.nanoTime();
        // Unanswered on purpose: the result is discarded, only the loading matters.
        validator.validate(builder.build("warm-up", "warm-up", policy.service(),
                questionnaires.get(policy.coverage().questionnaireUrl()), AnswerSet.empty(), clock.instant()));
        log.info("FHIR validator warmed up in {} ms", (System.nanoTime() - started) / 1_000_000);
    }
}
