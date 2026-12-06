package io.github.jordon_byers.fhirpipeline.priorauth.prefill;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * A stand-in for the model, active under the {@code stub-prefill} profile.
 * It returns canned output so the gate, the review flow and the run
 * inspector can be exercised before the real pre-filler (W7 M5) exists, and
 * so the evaluation harness has known-bad outputs to prove the gate against.
 *
 * <p>Each orderable service has one good answer set in
 * {@code prefill-fixtures/<service>.json}, with dates written as
 * {@code {{today-40d}}} relative to the request date. A scenario then
 * derives the output from it, mimicking a way real models misbehave.
 *
 * <p>No patient data is read: evidence references point at fixed
 * {@code stub-} ids, whatever patient the run is for.
 */
@Component
@Profile("stub-prefill")
public class FixturePrefiller implements QuestionnairePrefiller {

    /** How the canned output is derived; picked per run via {@code stubScenario}. */
    public enum Scenario {
        /** Every item answered and cited: passes the gate cleanly. */
        COMPLETE,
        /** Last item left out, as the contract asks when the chart is silent: flagged missing-required. */
        PARTIAL,
        /** Valid output wrapped in a markdown fence: tolerated as transport. */
        FENCED,
        /** Prose and truncated JSON: rejected wholesale. */
        MALFORMED_JSON,
        /** {@code "yes"} where a boolean belongs: rejected wholesale by the strict parse. */
        SCHEMA_VIOLATION,
        /** Adds an answer to a question the questionnaire doesn't ask: flagged unknown-item. */
        HALLUCINATED_ITEM,
        /** Correct answers with no citations: flagged no-evidence. */
        NO_EVIDENCE,
        /** The model call fails: the run falls back to manual entry. */
        TIMEOUT;

        static Scenario parse(String value) {
            if (value == null || value.isBlank()) {
                return COMPLETE;
            }
            try {
                return valueOf(value.strip().toUpperCase(Locale.ROOT).replace('-', '_'));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Unknown stub scenario '" + value + "'; expected one of "
                        + Arrays.stream(values()).map(Scenario::code).collect(Collectors.joining(", ")));
            }
        }

        public String code() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    private static final Pattern RELATIVE_DATE = Pattern.compile("\\{\\{today(?:-(\\d+)d)?}}");

    private final ObjectMapper json = new ObjectMapper();

    @Override
    public String prefill(PrefillRequest request) {
        Scenario scenario = Scenario.parse(request.stubScenario());
        ObjectNode output = fixture(request.service().code(), request.requestDate());
        ArrayNode answers = (ArrayNode) output.get("answers");
        return switch (scenario) {
            case COMPLETE -> write(output);
            case PARTIAL -> {
                answers.remove(answers.size() - 1);
                yield write(output);
            }
            case FENCED -> "```json\n" + write(output) + "\n```";
            case MALFORMED_JSON -> {
                String text = write(output);
                yield "Sure! Based on the chart, here are the answers:\n" + text.substring(0, text.length() / 2);
            }
            case SCHEMA_VIOLATION -> {
                firstWith(answers, "valueBoolean").put("valueBoolean", "yes");
                yield write(output);
            }
            case HALLUCINATED_ITEM -> {
                answers.addObject()
                        .put("linkId", "prior-bariatric-surgery")
                        .put("valueBoolean", false)
                        .putArray("evidence").add("Procedure/stub-none");
                yield write(output);
            }
            case NO_EVIDENCE -> {
                answers.forEach(answer -> ((ObjectNode) answer).remove("evidence"));
                yield write(output);
            }
            case TIMEOUT -> throw new IllegalStateException("model call timed out (simulated by the fixture stub)");
        };
    }

    @Override
    public String name() {
        return "fixture stub";
    }

    private ObjectNode fixture(String serviceCode, LocalDate today) {
        ClassPathResource resource = new ClassPathResource("prefill-fixtures/" + serviceCode + ".json");
        if (!resource.exists()) {
            throw new IllegalStateException("No pre-fill fixture for service '" + serviceCode + "'");
        }
        try (InputStream in = resource.getInputStream()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return (ObjectNode) json.readTree(resolveDates(text, today));
        } catch (IOException e) {
            throw new UncheckedIOException("Unreadable pre-fill fixture for '" + serviceCode + "'", e);
        }
    }

    static String resolveDates(String text, LocalDate today) {
        Matcher m = RELATIVE_DATE.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            long days = m.group(1) == null ? 0 : Long.parseLong(m.group(1));
            m.appendReplacement(out, today.minusDays(days).toString());
        }
        return m.appendTail(out).toString();
    }

    private static ObjectNode firstWith(ArrayNode answers, String field) {
        for (JsonNode answer : answers) {
            if (answer.has(field)) {
                return (ObjectNode) answer;
            }
        }
        throw new IllegalStateException("Fixture has no answer with " + field);
    }

    private String write(JsonNode node) {
        try {
            return json.writerWithDefaultPrettyPrinter().writeValueAsString(node);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
