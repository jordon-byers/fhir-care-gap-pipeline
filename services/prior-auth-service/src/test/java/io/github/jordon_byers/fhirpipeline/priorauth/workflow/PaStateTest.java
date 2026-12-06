package io.github.jordon_byers.fhirpipeline.priorauth.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class PaStateTest {

    @Test
    void terminalStatesHaveNoWayOut() {
        Arrays.stream(PaState.values()).filter(PaState::terminal)
                .forEach(s -> assertThat(s.next()).as(s.name()).isEmpty());
    }

    @Test
    void theModelStepIsExactlyOneStateAndCannotReachSubmissionDirectly() {
        assertThat(Arrays.stream(PaState.values()).filter(s -> s.kind() == PaState.Kind.MODEL))
                .containsExactly(PaState.PREFILL);
        assertThat(PaState.PREFILL.next()).containsExactlyInAnyOrder(PaState.VALIDATION, PaState.HUMAN_REVIEW);
    }

    @Test
    void onlyHumanReviewLeadsToSubmission() {
        assertThat(Arrays.stream(PaState.values()).filter(s -> s.canMoveTo(PaState.SUBMITTED)))
                .containsExactly(PaState.HUMAN_REVIEW);
    }

    @Test
    void everyNonTerminalStateIsReachableFromCreated() {
        var reached = java.util.EnumSet.of(PaState.CREATED);
        var frontier = new java.util.ArrayDeque<>(reached);
        while (!frontier.isEmpty()) {
            for (PaState next : frontier.pop().next()) {
                if (reached.add(next)) frontier.add(next);
            }
        }
        assertThat(reached).containsExactlyInAnyOrder(PaState.values());
    }
}
