package io.github.jordon_byers.fhirpipeline.priorauth.workflow;

import static io.github.jordon_byers.fhirpipeline.priorauth.workflow.PriorAuthWorkflowTest.GOOD_GLP1_OUTPUT;
import static io.github.jordon_byers.fhirpipeline.priorauth.workflow.PriorAuthWorkflowTest.glp1Answers;
import static io.github.jordon_byers.fhirpipeline.priorauth.workflow.PriorAuthWorkflowTest.workflow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.WorkflowExceptions.InvalidAnswersException;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import io.micrometer.tracing.test.simple.SimpleSpan;
import io.micrometer.tracing.test.simple.SimpleTracer;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The spans a run produces, recorded through the same Observation → tracing handler path as production. */
class WorkflowTracingTest {

    private final SimpleTracer tracer = new SimpleTracer();
    private final ObservationRegistry registry = ObservationRegistry.create();
    private final RunTelemetry telemetry = new RunTelemetry(registry, tracer);

    WorkflowTracingTest() {
        registry.observationConfig().observationHandler(new DefaultTracingObservationHandler(tracer));
    }

    private SimpleSpan span(String name) {
        List<SimpleSpan> named = spans(name);
        assertThat(named).as("spans named %s", name).hasSize(1);
        return named.getFirst();
    }

    private List<SimpleSpan> spans(String name) {
        return tracer.getSpans().stream().filter(s -> s.getName().equals(name)).toList();
    }

    private List<String> children(SimpleSpan parent) {
        return tracer.getSpans().stream()
                .filter(s -> parent.getSpanId().equals(s.getParentId()))
                .map(SimpleSpan::getName)
                .toList();
    }

    private static List<String> events(SimpleSpan span) {
        return span.getEvents().stream().map(Map.Entry::getValue).toList();
    }

    @Test
    void startIsOneSpanWithTransitionsAsEventsAndWorkAsChildren() {
        PaRun run = workflow(request -> GOOD_GLP1_OUTPUT, telemetry).start("patient-1", "glp1-ra");

        SimpleSpan start = span("pa.start");
        assertThat(children(start)).containsExactly("pa.coverage_check", "pa.prefill", "pa.validation");
        assertThat(events(start)).containsExactly("CREATED → COVERAGE_CHECK", "COVERAGE_CHECK → PREFILL",
                "PREFILL → VALIDATION", "VALIDATION → HUMAN_REVIEW");
        assertThat(start.getTags()).containsEntry("pa.run.id", run.id().toString())
                .containsEntry("pa.service", "glp1-ra")
                .containsEntry("pa.state", "HUMAN_REVIEW");
        assertThat(span("pa.coverage_check").getTags()).containsEntry("pa.coverage.pa_required", "true");
        assertThat(span("pa.prefill").getTags()).containsEntry("pa.prefill.output_chars",
                String.valueOf(GOOD_GLP1_OUTPUT.length()));
        assertThat(span("pa.validation").getTags()).containsEntry("pa.answers.source", "model")
                .containsEntry("pa.gate.parsed", "true")
                .containsEntry("pa.issue.count", "0");
    }

    /** What Spring AI does inside a pre-filler: its own observations, which must land under pa.prefill. */
    @Test
    void modelAndToolSpansNestUnderPrefill() {
        workflow(request -> {
            Observation.createNotStarted("gen_ai.client.operation", registry).observe(() ->
                    Observation.createNotStarted("spring.ai.tool", registry).observe(() -> { }));
            return GOOD_GLP1_OUTPUT;
        }, telemetry).start("patient-1", "glp1-ra");

        assertThat(children(span("pa.prefill"))).containsExactly("gen_ai.client.operation");
        assertThat(children(span("gen_ai.client.operation"))).containsExactly("spring.ai.tool");
    }

    @Test
    void aFailedModelCallIsAnErrorOnItsSpanNotOnTheRun() {
        workflow(request -> {
            throw new IllegalStateException("model timed out");
        }, telemetry).start("patient-1", "glp1-ra");

        assertThat(span("pa.prefill").getError()).hasMessage("model timed out");
        assertThat(span("pa.start").getError()).isNull();
        assertThat(span("pa.start").getTags()).containsEntry("pa.state", "HUMAN_REVIEW");
        assertThat(spans("pa.validation")).isEmpty();
    }

    @Test
    void rejectedOutputIsTaggedWithItsIssueCodes() {
        workflow(request -> "Sure! {", telemetry).start("patient-1", "glp1-ra");

        assertThat(span("pa.validation").getTags()).containsEntry("pa.gate.parsed", "false")
                .containsEntry("pa.issue.codes", "malformed-output");
    }

    @Test
    void reviewCoversValidationSubmissionAndThePayerDecision() {
        PriorAuthWorkflow workflow = workflow(request -> GOOD_GLP1_OUTPUT, telemetry);
        PaRun run = workflow.start("patient-1", "glp1-ra");

        workflow.review(run.id(), glp1Answers(true));

        SimpleSpan review = span("pa.review");
        assertThat(children(review)).containsExactly("pa.validation", "pa.pas.build", "pa.pas.validate",
                "pa.payer.submit");
        assertThat(events(review)).containsExactly("HUMAN_REVIEW → SUBMITTED", "SUBMITTED → APPROVED");
        assertThat(review.getTags()).containsEntry("pa.state", "APPROVED");
        assertThat(span("pa.payer.submit").getTags()).containsEntry("pa.outcome", "APPROVED");
        assertThat(span("pa.pas.validate").getTags()).containsEntry("pa.pas.valid", "true");
        assertThat(spans("pa.validation")).extracting(s -> s.getTags().get("pa.answers.source"))
                .containsExactly("model", "clinician");
    }

    @Test
    void answersTheClinicianMustFixAreNotTracedAsErrors() {
        PriorAuthWorkflow workflow = workflow(request -> GOOD_GLP1_OUTPUT, telemetry);
        PaRun run = workflow.start("patient-1", "glp1-ra");

        assertThatThrownBy(() -> workflow.review(run.id(), AnswerSet.empty()))
                .isInstanceOf(InvalidAnswersException.class);

        SimpleSpan review = span("pa.review");
        assertThat(review.getError()).isNull();
        assertThat(review.getTags()).containsEntry("pa.state", "HUMAN_REVIEW");
        assertThat(children(review)).containsExactly("pa.validation");
    }

    @Test
    void tracesCarryNoPatientIdentifiersAnswersOrModelOutput() {
        PriorAuthWorkflow workflow = workflow(request -> GOOD_GLP1_OUTPUT, telemetry);
        PaRun run = workflow.start("patient-7f3a", "glp1-ra");
        workflow.review(run.id(), glp1Answers(true));

        List<String> recorded = tracer.getSpans().stream()
                .flatMap(s -> Stream.concat(s.getTags().values().stream(), events(s).stream()))
                .toList();
        assertThat(recorded).isNotEmpty().noneMatch(v -> v.contains("patient-7f3a")
                || v.contains("Condition/") || v.contains("HbA1c") || v.contains("2026-10-22")
                || v.contains("Approved, authorization"));
    }
}
