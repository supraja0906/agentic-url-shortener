package com.agentic.shortener;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Records click analytics off the redirect path. A redirect must stay fast and must
 * not fail because analytics hiccuped, so recording is asynchronous and failures are
 * logged rather than propagated. Trade-off: a click can be lost if the process dies
 * before the async write lands — acceptable for counts, and stated in the docs.
 * A production system would publish to a queue and aggregate from there.
 */
@Component
public class ClickRecorder {

    private static final Logger log = LoggerFactory.getLogger(ClickRecorder.class);

    private final LinkRepository repository;

    public ClickRecorder(LinkRepository repository) {
        this.repository = repository;
    }

    @Async
    public void record(String code) {
        try {
            repository.recordClick(code, Instant.now());
        } catch (Exception e) {
            log.warn("Failed to record click for code {}", code, e);
        }
    }
}
