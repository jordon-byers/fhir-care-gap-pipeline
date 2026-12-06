package io.github.jordon_byers.fhirpipeline.priorauth.questionnaire;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.parser.StrictErrorHandler;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.hl7.fhir.r4.model.Questionnaire;
import org.hl7.fhir.r4.model.Questionnaire.QuestionnaireItemType;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * The payer's DTR questionnaires: FHIR {@code Questionnaire} resources under
 * {@code classpath:questionnaires/}, parsed strictly with HAPI at startup and
 * indexed by canonical URL. A malformed or unsupported questionnaire fails
 * deployment rather than the first prior-auth request.
 *
 * <p>Supported shape: a flat list of boolean, decimal, date and string items.
 * That covers the illustrative policies; nested groups and enableWhen logic
 * are deliberately out of scope.
 */
@Component
public class QuestionnaireRegistry {

    static final Set<QuestionnaireItemType> SUPPORTED_TYPES = EnumSet.of(
            QuestionnaireItemType.BOOLEAN,
            QuestionnaireItemType.DECIMAL,
            QuestionnaireItemType.DATE,
            QuestionnaireItemType.STRING);

    /** A questionnaire item as the API and UI see it. */
    public record Question(String linkId, String text, String type, boolean required) {
    }

    private final Map<String, Questionnaire> byUrl;

    public QuestionnaireRegistry(FhirContext fhirContext) {
        Map<String, Questionnaire> loaded = new LinkedHashMap<>();
        try {
            for (Resource file : new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:questionnaires/*.json")) {
                Questionnaire q = fhirContext.newJsonParser()
                        .setParserErrorHandler(new StrictErrorHandler())
                        .parseResource(Questionnaire.class, file.getContentAsString(StandardCharsets.UTF_8));
                check(q, file.getFilename());
                if (loaded.put(q.getUrl(), q) != null) {
                    throw new IllegalStateException("Duplicate questionnaire URL " + q.getUrl());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read questionnaires", e);
        }
        this.byUrl = Collections.unmodifiableMap(loaded);
    }

    private static void check(Questionnaire q, String file) {
        if (!q.hasUrl()) {
            throw new IllegalStateException(file + ": questionnaire has no canonical url");
        }
        for (Questionnaire.QuestionnaireItemComponent item : q.getItem()) {
            if (!SUPPORTED_TYPES.contains(item.getType()) || item.hasItem()) {
                throw new IllegalStateException(file + ": item " + item.getLinkId()
                        + " must be a flat boolean, decimal, date or string item");
            }
        }
    }

    public Optional<Questionnaire> find(String url) {
        return Optional.ofNullable(byUrl.get(url));
    }

    public Questionnaire get(String url) {
        return find(url).orElseThrow(() -> new IllegalArgumentException("Unknown questionnaire " + url));
    }

    public List<Question> questions(String url) {
        return get(url).getItem().stream()
                .map(i -> new Question(i.getLinkId(), i.getText(), i.getType().toCode(), i.getRequired()))
                .toList();
    }

    public Set<String> urls() {
        return byUrl.keySet();
    }
}
