package io.github.jordon_byers.fhirpipeline.priorauth.api;

import io.github.jordon_byers.fhirpipeline.priorauth.coverage.CoveragePolicy;
import io.github.jordon_byers.fhirpipeline.priorauth.prefill.FixturePrefiller;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.AnswerSet;
import io.github.jordon_byers.fhirpipeline.priorauth.questionnaire.QuestionnaireRegistry;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.PaRun;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.PaState;
import io.github.jordon_byers.fhirpipeline.priorauth.workflow.PriorAuthWorkflow;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/prior-auth")
public class PriorAuthController {

    /**
     * @param stubScenario optional; picks the fixture stub's canned output (e.g. {@code malformed-json})
     *                     when the {@code stub-prefill} profile is active, ignored otherwise
     */
    public record StartRun(@NotBlank String patientId, @NotBlank String serviceCode, String stubScenario) {
    }

    public record ServiceView(String code, String display, boolean priorAuthRequired, String summary, String detail,
            List<QuestionnaireRegistry.Question> questions) {
    }

    public record GraphView(List<Node> nodes, List<Edge> edges) {
        public record Node(PaState state, PaState.Kind kind) {
        }

        public record Edge(PaState from, PaState to) {
        }
    }

    /**
     * @param stubScenarios what {@link StartRun#stubScenario()} accepts; empty unless the fixture stub is active
     */
    public record PrefillerView(String name, List<String> stubScenarios) {
    }

    private final PriorAuthWorkflow workflow;
    private final QuestionnaireRegistry questionnaires;
    private final PrefillerView prefiller;

    public PriorAuthController(PriorAuthWorkflow workflow, QuestionnaireRegistry questionnaires,
            ObjectProvider<FixturePrefiller> stub) {
        this.workflow = workflow;
        this.questionnaires = questionnaires;
        this.prefiller = new PrefillerView(workflow.prefillerName(), stub.getIfAvailable() == null
                ? List.of()
                : Arrays.stream(FixturePrefiller.Scenario.values()).map(FixturePrefiller.Scenario::code).toList());
    }

    /** Which pre-filler runs the PREFILL step, so the inspector can label it and offer stub scenarios. */
    @GetMapping("/prefiller")
    public PrefillerView prefiller() {
        return prefiller;
    }

    /** The orderable services and their CRD answers. */
    @GetMapping("/services")
    public List<ServiceView> services() {
        return workflow.policies().all().stream().map(this::serviceView).toList();
    }

    /** The state graph, for drawing the inspector's diagram. */
    @GetMapping("/graph")
    public GraphView graph() {
        return new GraphView(
                Arrays.stream(PaState.values()).map(s -> new GraphView.Node(s, s.kind())).toList(),
                Arrays.stream(PaState.values())
                        .flatMap(s -> s.next().stream().map(n -> new GraphView.Edge(s, n)))
                        .toList());
    }

    @PostMapping("/runs")
    public ResponseEntity<RunView> start(@Valid @RequestBody StartRun request) {
        PaRun run = workflow.start(request.patientId(), request.serviceCode(), request.stubScenario());
        return ResponseEntity.created(URI.create("/api/prior-auth/runs/" + run.id())).body(view(run));
    }

    /** The 50 newest runs, optionally only one patient's. */
    @GetMapping("/runs")
    public List<RunView.Summary> recent(@RequestParam(required = false) String patientId) {
        return workflow.recent(50, patientId).stream().map(RunView.Summary::of).toList();
    }

    @GetMapping("/runs/{id}")
    public RunView get(@PathVariable UUID id) {
        return view(workflow.find(id));
    }

    /** The clinician's confirmed answers. 422 with the issues if they don't satisfy the questionnaire. */
    @PostMapping("/runs/{id}/review")
    public RunView review(@PathVariable UUID id, @Valid @RequestBody AnswerSet confirmed) {
        return view(workflow.review(id, confirmed));
    }

    private RunView view(PaRun run) {
        String url = run.coverage() == null ? null : run.coverage().questionnaireUrl();
        return RunView.of(run, url == null ? List.of() : questionnaires.questions(url));
    }

    private ServiceView serviceView(CoveragePolicy policy) {
        var card = policy.coverage();
        return new ServiceView(policy.service().code(), policy.service().display(), card.priorAuthRequired(),
                card.summary(), card.detail(),
                card.questionnaireUrl() == null ? List.of() : questionnaires.questions(card.questionnaireUrl()));
    }
}
