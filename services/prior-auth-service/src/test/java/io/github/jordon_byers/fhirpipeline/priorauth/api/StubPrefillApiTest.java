package io.github.jordon_byers.fhirpipeline.priorauth.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import net.minidev.json.JSONArray;
import net.minidev.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** The model-shaped path over HTTP, with the fixture stub standing in for the model. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("stub-prefill")
class StubPrefillApiTest {

    @Autowired
    private MockMvc mvc;

    private String start(String scenario) throws Exception {
        return mvc.perform(post("/api/prior-auth/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"patientId": "patient-1", "serviceCode": "glp1-ra", "stubScenario": "%s"}"""
                                .formatted(scenario)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("HUMAN_REVIEW"))
                .andExpect(jsonPath("$.prefill.source").value("fixture stub"))
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void advertisesTheStubAndItsScenarios() throws Exception {
        mvc.perform(get("/api/prior-auth/prefiller"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("fixture stub"))
                .andExpect(jsonPath("$.stubScenarios[0]").value("complete"))
                .andExpect(jsonPath("$.stubScenarios", hasSize(8)));
    }

    @Test
    void cleanProposalsCanBeConfirmedAsIsAndApproved() throws Exception {
        String run = start("complete");
        String id = JsonPath.read(run, "$.id");
        JSONArray proposed = JsonPath.read(run, "$.prefill.answers.answers");

        mvc.perform(post("/api/prior-auth/runs/" + id + "/review").contentType(MediaType.APPLICATION_JSON)
                        .content(new JSONObject(Map.of("answers", proposed)).toJSONString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPROVED"))
                .andExpect(jsonPath("$.decision.authorizationNumber").value(startsWith("PA-")));
    }

    @Test
    void rejectedOutputShowsWhyAndProposesNothing() throws Exception {
        String run = start("malformed-json");

        List<String> states = JsonPath.read(run, "$.history[*].to");
        assertThat(states).contains("VALIDATION");
        assertThat((String) JsonPath.read(run, "$.issues[0].code"))
                .isEqualTo("malformed-output");
        assertThat((String) JsonPath.read(run, "$.prefill.rawOutput"))
                .startsWith("Sure!");
        assertThat((List<?>) JsonPath.read(run, "$.prefill.answers.answers"))
                .isEmpty();
    }

    @Test
    void unknownScenariosDegradeToManualEntry() throws Exception {
        mvc.perform(post("/api/prior-auth/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\": \"p\", \"serviceCode\": \"glp1-ra\", \"stubScenario\": \"nope\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.prefill.error").value(startsWith("Unknown stub scenario")))
                .andExpect(jsonPath("$.issues", hasSize(4)));
    }
}
