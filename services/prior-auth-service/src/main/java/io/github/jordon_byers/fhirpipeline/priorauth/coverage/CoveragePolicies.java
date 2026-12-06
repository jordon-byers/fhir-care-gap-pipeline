package io.github.jordon_byers.fhirpipeline.priorauth.coverage;

import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Every coverage policy, by orderable service code. Adding a policy is a new
 * {@code @Component}; startup fails if its questionnaire doesn't exist or two
 * policies claim the same code.
 */
@Component
public class CoveragePolicies {

    private final Map<String, CoveragePolicy> byCode;

    public CoveragePolicies(List<CoveragePolicy> policies, QuestionnaireRegistry questionnaires) {
        this.byCode = policies.stream()
                .collect(Collectors.toMap(p -> p.service().code(), Function.identity(), (a, b) -> {
                    throw new IllegalStateException("Two policies for " + a.service().code());
                }));
        for (CoveragePolicy policy : policies) {
            String url = policy.coverage().questionnaireUrl();
            if (url != null && questionnaires.find(url).isEmpty()) {
                throw new IllegalStateException(policy.service().code() + " references unknown questionnaire " + url);
            }
        }
    }

    public Optional<CoveragePolicy> find(String serviceCode) {
        return Optional.ofNullable(byCode.get(serviceCode));
    }

    public List<CoveragePolicy> all() {
        return byCode.values().stream().sorted(Comparator.comparing(p -> p.service().display())).toList();
    }
}
