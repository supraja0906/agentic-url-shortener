package com.agentic.scenarios;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ScenarioIntegrationTest {

    @Autowired
    private MockMvc mvc;

    private String startRun(String url) throws Exception {
        MvcResult result = mvc.perform(post(url))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getContentAsString()
                .replaceAll(".*\"runId\":\"([^\"]+)\".*", "$1");
    }

    private String pollStatus(String runId, String wanted) throws Exception {
        String status = "";
        for (int i = 0; i < 100; i++) {
            String body = mvc.perform(get("/api/orchestration/runs/" + runId))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            status = body.replaceAll(".*\"status\":\"([^\"]+)\".*", "$1");
            if (status.equals(wanted)) return body;
            Thread.sleep(100);
        }
        return status;
    }

    @Test
    void greenfieldRunsEndToEndWithRetryAndApprovals() throws Exception {
        String runId = startRun("/api/orchestration/scenarios/greenfield/run?autoApprove=true");
        String body = pollStatus(runId, "COMPLETED");
        assertThat(body).contains("\"COMPLETED\"");

        String audit = mvc.perform(get("/api/orchestration/runs/" + runId + "/audit"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        // Simulated transient failure -> bounded retry -> recovery, all audited.
        assertThat(audit).contains("NODE_ATTEMPT_FAILED", "RETRY_SCHEDULED", "NODE_RECOVERED",
                "APPROVAL_GRANTED", "RUN_COMPLETED");
    }

    @Test
    void brownfieldPausesForSchemaApprovalThenCompletes() throws Exception {
        String runId = startRun("/api/orchestration/scenarios/brownfield/run");
        pollStatus(runId, "WAITING_APPROVAL");

        String artifacts = mvc.perform(get("/api/orchestration/runs/" + runId + "/artifacts"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(artifacts).contains("impact-analysis");

        mvc.perform(post("/api/orchestration/runs/" + runId + "/approve"))
                .andExpect(status().isOk());
        // Release also needs approval; approve again when it pauses there.
        String status = pollStatus(runId, "WAITING_APPROVAL");
        if (status.contains("WAITING_APPROVAL")) {
            mvc.perform(post("/api/orchestration/runs/" + runId + "/approve"))
                    .andExpect(status().isOk());
        }
        pollStatus(runId, "COMPLETED");
    }

    @Test
    void ambiguousSurfacesClarificationBeforeImplementation() throws Exception {
        String runId = startRun("/api/orchestration/scenarios/ambiguous/run?autoApprove=true");
        pollStatus(runId, "COMPLETED");

        String artifacts = mvc.perform(get("/api/orchestration/runs/" + runId + "/artifacts"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(artifacts).contains("clarifying-questions", "Assumptions adopted");

        String decisions = mvc.perform(get("/api/orchestration/runs/" + runId + "/decisions"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(decisions).contains("parentDecisionId");
    }

    @Test
    void injectedReleaseFailureRollsBack() throws Exception {
        String runId = startRun(
                "/api/orchestration/scenarios/greenfield/run?autoApprove=true&failAt=release-readiness");
        String body = pollStatus(runId, "FAILED");
        assertThat(body).contains("\"FAILED\"");

        String audit = mvc.perform(get("/api/orchestration/runs/" + runId + "/audit"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(audit).contains("ROLLBACK");
    }

    @Test
    void metricsEndpointReportsReliability() throws Exception {
        startRun("/api/orchestration/scenarios/greenfield/run?autoApprove=true");
        mvc.perform(get("/api/orchestration/metrics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRuns").isNumber())
                .andExpect(jsonPath("$.successRate").isNumber())
                .andExpect(jsonPath("$.mttrMillis").isNumber());
    }

    @Test
    void unknownScenarioIsRejected() throws Exception {
        mvc.perform(post("/api/orchestration/scenarios/nope/run"))
                .andExpect(status().isBadRequest());
    }
}
