package io.github.jordon_byers.fhirpipeline.priorauth.workflow;

import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.ValidationIssue;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The workflow's spans, through the Micrometer Observation API (bridged to
 * OpenTelemetry). One span per entry point ({@code pa.start},
 * {@code pa.review}) whose events are the run's state transitions, and child
 * spans for the work done in each state. Anything instrumented with the same
 * API and called inside one of these spans nests under it: Spring AI's model
 * and tool calls inside {@code pa.prefill}, an HTTP payer client inside
 * {@code pa.payer.submit}.
 *
 * <p>Attributes carry the run id and facts about the process (service code,
 * pre-filler, outcome, validation issue codes). Never patient identifiers,
 * answers, notes or model output: traces leave the boundary that protects
 * clinical data, and the run id is enough to join a trace to the run record.
 */
@Component
public class RunTelemetry {

    public static final RunTelemetry NOOP = new RunTelemetry(ObservationRegistry.NOOP, Tracer.NOOP);

    static final String RUN_ID = "pa.run.id";
    static final String SERVICE = "pa.service";
    static final String STATE = "pa.state";
    static final String PA_REQUIRED = "pa.coverage.pa_required";
    static final String PREFILLER = "pa.prefiller";
    static final String OUTPUT_CHARS = "pa.prefill.output_chars";
    static final String ANSWERS_SOURCE = "pa.answers.source";
    static final String GATE_PARSED = "pa.gate.parsed";
    static final String ISSUE_COUNT = "pa.issue.count";
    static final String ISSUE_CODES = "pa.issue.codes";
    static final String PAS_VALID = "pa.pas.valid";
    static final String PAS_WARNINGS = "pa.pas.warning_count";
    static final String OUTCOME = "pa.outcome";

    private final ObservationRegistry registry;
    private final Tracer tracer;

    @Autowired
    public RunTelemetry(ObservationRegistry registry, ObjectProvider<Tracer> tracer) {
        this(registry, tracer.getIfAvailable(() -> Tracer.NOOP));
    }

    RunTelemetry(ObservationRegistry registry, Tracer tracer) {
        this.registry = registry;
        this.tracer = tracer;
    }

    /**
     * Runs {@code work} in a span named {@code name}, current for its
     * duration so nested instrumentation becomes its children. The work gets
     * the observation to add attributes; an exception is recorded on the span
     * and rethrown.
     */
    <T> T observe(String name, PaRun run, Function<Observation, T> work) {
        Observation observation = Observation.createNotStarted(name, registry)
                .lowCardinalityKeyValue(SERVICE, run.service().code())
                .highCardinalityKeyValue(RUN_ID, run.id().toString())
                .start();
        try (Observation.Scope scope = observation.openScope()) {
            return work.apply(observation);
        } catch (RuntimeException e) {
            observation.error(e);
            throw e;
        } finally {
            observation.stop();
        }
    }

    /** Records a transition as an event on the current span: states only, never the note. */
    void transition(PaState from, PaState to) {
        Span span = tracer.currentSpan();
        if (span != null) {
            span.event(from + " → " + to);
        }
    }

    static void tagIssues(Observation observation, List<ValidationIssue> issues) {
        observation.highCardinalityKeyValue(ISSUE_COUNT, String.valueOf(issues.size()));
        if (!issues.isEmpty()) {
            observation.highCardinalityKeyValue(ISSUE_CODES,
                    issues.stream().map(ValidationIssue::code).distinct().sorted().collect(Collectors.joining(",")));
        }
    }
}
