package io.github.jordon_byers.fhirpipeline.priorauth.api;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** The HTTP contract the explorer's run inspector will use, end to end through the real context. */
@SpringBootTest
@AutoConfigureMockMvc
class PriorAuthApiTest {

    @Autowired
    private MockMvc mvc;

    private String startGlp1Run() throws Exception {
        String body = mvc.perform(post("/api/prior-auth/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\": \"patient-1\", \"serviceCode\": \"glp1-ra\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", startsWith("/api/prior-auth/runs/")))
                .andExpect(jsonPath("$.state").value("HUMAN_REVIEW"))
                .andExpect(jsonPath("$.stateKind").value("HUMAN"))
                .andExpect(jsonPath("$.questions", hasSize(4)))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    @Test
    void listsServicesWithTheirCoverageAnswers() throws Exception {
        mvc.perform(get("/api/prior-auth/services"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[?(@.code=='screening-colonoscopy')].priorAuthRequired").value(false));
    }

    @Test
    void exposesTheStateGraph() throws Exception {
        mvc.perform(get("/api/prior-auth/graph"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodes", hasSize(11)))
                .andExpect(jsonPath("$.nodes[?(@.state=='PREFILL')].kind").value("MODEL"));
    }

    @Test
    void runsAPriorAuthFromOrderToApprovalOverHttp() throws Exception {
        String id = startGlp1Run();
        String hba1cDate = LocalDate.now(ZoneOffset.UTC).minusDays(30).toString();

        mvc.perform(post("/api/prior-auth/runs/" + id + "/review").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"answers": [
                                  {"linkId": "t2dm-diagnosis", "valueBoolean": true},
                                  {"linkId": "metformin-trial", "valueBoolean": true},
                                  {"linkId": "latest-hba1c", "valueDecimal": 6.2},
                                  {"linkId": "latest-hba1c-date", "valueDate": "%s"}
                                ]}""".formatted(hba1cDate)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPROVED"))
                .andExpect(jsonPath("$.decision.authorizationNumber").value(startsWith("PA-")))
                .andExpect(jsonPath("$.history[-1].from").value("SUBMITTED"));

        mvc.perform(get("/api/prior-auth/runs/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPROVED"));
    }

    @Test
    void invalidAnswersReturn422WithPerItemIssues() throws Exception {
        String id = startGlp1Run();

        mvc.perform(post("/api/prior-auth/runs/" + id + "/review").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\": [{\"linkId\": \"t2dm-diagnosis\", \"valueDecimal\": 1}]}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.issues[0].linkId").value("t2dm-diagnosis"))
                .andExpect(jsonPath("$.issues[0].code").value("wrong-type"));
    }

    @Test
    void reportsManualEntryWithNoStubScenariosByDefault() throws Exception {
        mvc.perform(get("/api/prior-auth/prefiller"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("none (manual entry)"))
                .andExpect(jsonPath("$.stubScenarios", hasSize(0)));
    }

    @Test
    void listsOnePatientsRuns() throws Exception {
        String patient = "patient-" + System.nanoTime();
        mvc.perform(post("/api/prior-auth/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\": \"%s\", \"serviceCode\": \"cgm\"}".formatted(patient)))
                .andExpect(status().isCreated());
        startGlp1Run();

        mvc.perform(get("/api/prior-auth/runs").param("patientId", patient))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].patientId").value(patient));
    }

    @Test
    void mapsRequestErrorsToStatusCodes() throws Exception {
        mvc.perform(post("/api/prior-auth/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\": \"p\", \"serviceCode\": \"nope\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/prior-auth/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\": \"\", \"serviceCode\": \"glp1-ra\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/prior-auth/runs/00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound());
    }
}
