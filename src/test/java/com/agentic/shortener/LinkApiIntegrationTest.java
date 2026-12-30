package com.agentic.shortener;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class LinkApiIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private LinkRepository repository;

    private String createLink(String json) throws Exception {
        MvcResult result = mvc.perform(post("/api/links")
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        return body.replaceAll(".*\"code\":\"([^\"]+)\".*", "$1");
    }

    @Test
    void createsLinkWithGeneratedCodeAndRedirects() throws Exception {
        String code = createLink("{\"longUrl\":\"https://example.com/page\"}");
        assertThat(code).hasSize(7);

        mvc.perform(get("/" + code))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://example.com/page"));
    }

    @Test
    void redirectRecordsClickAnalyticsAsynchronously() throws Exception {
        String code = createLink("{\"longUrl\":\"https://example.com/counted\",\"alias\":\"counted1\"}");
        mvc.perform(get("/" + code)).andExpect(status().isFound());
        mvc.perform(get("/" + code)).andExpect(status().isFound());

        // Click recording is async; poll stats briefly instead of sleeping fixed time.
        long clicks = 0;
        for (int i = 0; i < 50 && clicks < 2; i++) {
            String stats = mvc.perform(get("/api/links/" + code + "/stats"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(code))
                    .andReturn().getResponse().getContentAsString();
            clicks = Long.parseLong(stats.replaceAll(".*\"clickCount\":(\\d+).*", "$1"));
            if (clicks < 2) Thread.sleep(100);
        }
        assertThat(clicks).isEqualTo(2);
    }

    @Test
    void customAliasWorksAndDuplicateAliasConflicts() throws Exception {
        createLink("{\"longUrl\":\"https://example.com/a\",\"alias\":\"myalias\"}");
        mvc.perform(post("/api/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"longUrl\":\"https://example.com/b\",\"alias\":\"myalias\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("CONFLICT"));
    }

    @Test
    void rejectsInvalidUrlReservedAliasAndBadAlias() throws Exception {
        mvc.perform(post("/api/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"longUrl\":\"not-a-url\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"longUrl\":\"ftp://example.com\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"longUrl\":\"https://example.com\",\"alias\":\"api\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("RESERVED_ALIAS"));
        mvc.perform(post("/api/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"longUrl\":\"https://example.com\",\"alias\":\"x!\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsPastExpiry() throws Exception {
        String past = Instant.now().minus(1, ChronoUnit.HOURS).toString();
        mvc.perform(post("/api/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"longUrl\":\"https://example.com\",\"expiresAt\":\"" + past + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_EXPIRY"));
    }

    @Test
    void expiredLinkReturnsGone() throws Exception {
        repository.save(new Link("expired1", "https://example.com/old",
                Instant.now().minus(2, ChronoUnit.DAYS),
                Instant.now().minus(1, ChronoUnit.DAYS), null));
        mvc.perform(get("/expired1")).andExpect(status().isGone());
        mvc.perform(get("/api/links/expired1/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expired").value(true));
    }

    @Test
    void unknownCodeReturnsNotFound() throws Exception {
        mvc.perform(get("/doesnotexist")).andExpect(status().isNotFound());
        mvc.perform(get("/api/links/doesnotexist/stats")).andExpect(status().isNotFound());
    }

    @Test
    void deleteSoftDisablesLink() throws Exception {
        String code = createLink("{\"longUrl\":\"https://example.com/gone\",\"alias\":\"gonelink\"}");
        mvc.perform(get("/" + code)).andExpect(status().isFound()); // populate cache
        mvc.perform(delete("/api/links/" + code)).andExpect(status().isNoContent());
        // Cache eviction means the very next redirect is Gone, not a stale redirect.
        mvc.perform(get("/" + code)).andExpect(status().isGone());
        mvc.perform(get("/api/links/" + code + "/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
    }

    @Test
    void idempotencyKeyReplayReturnsOriginalLink() throws Exception {
        String json = "{\"longUrl\":\"https://example.com/idem\"}";
        MvcResult first = mvc.perform(post("/api/links")
                        .contentType(MediaType.APPLICATION_JSON).content(json)
                        .header("Idempotency-Key", "test-key-123"))
                .andExpect(status().isCreated()).andReturn();
        MvcResult replay = mvc.perform(post("/api/links")
                        .contentType(MediaType.APPLICATION_JSON).content(json)
                        .header("Idempotency-Key", "test-key-123"))
                .andExpect(status().isOk()).andReturn();
        // Same link returned (timestamp precision may differ after DB round-trip).
        String firstCode = first.getResponse().getContentAsString()
                .replaceAll(".*\"code\":\"([^\"]+)\".*", "$1");
        String replayCode = replay.getResponse().getContentAsString()
                .replaceAll(".*\"code\":\"([^\"]+)\".*", "$1");
        assertThat(replayCode).isEqualTo(firstCode);
    }

    @Test
    void healthEndpointIsUp() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
