package io.github.jordon_byers.fhirpipeline.priorauth;

import static org.assertj.core.api.Assertions.assertThat;

import ca.uhn.fhir.validation.FhirValidator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Boots the full context: catches wiring and config mistakes unit tests can't see. */
@SpringBootTest
class PriorAuthApplicationTest {

    @Autowired
    private FhirValidator fhirValidator;

    @Test
    void contextLoads() {
        assertThat(fhirValidator).isNotNull();
    }
}
