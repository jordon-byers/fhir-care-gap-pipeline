package io.github.jordon_byers.fhirpipeline.priorauth.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class TracingConfigTest {

    private final ObservationPredicate predicate = new TracingConfig().skipActuatorRequests();

    private boolean traced(String uri) {
        var context = new ServerRequestObservationContext(new MockHttpServletRequest("GET", uri),
                new MockHttpServletResponse());
        return predicate.test("http.server.requests", context);
    }

    @Test
    void skipsProbesButTracesTheApi() {
        assertThat(traced("/actuator/health/liveness")).isFalse();
        assertThat(traced("/api/prior-auth/runs")).isTrue();
        assertThat(predicate.test("pa.prefill", new Observation.Context())).isTrue();
    }
}
