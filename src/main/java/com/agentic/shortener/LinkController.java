package com.agentic.shortener;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/links")
public class LinkController {

    private final LinkService service;
    private final String baseUrl;

    public LinkController(LinkService service, @Value("${app.base-url}") String baseUrl) {
        this.service = service;
        this.baseUrl = baseUrl;
    }

    /**
     * Creates a short link. Send an {@code Idempotency-Key} header to make retries
     * safe: a replay returns the original link with 200 instead of creating a duplicate.
     */
    @PostMapping
    public ResponseEntity<LinkDtos.LinkResponse> create(
            @Valid @RequestBody LinkDtos.CreateLinkRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        LinkService.CreateResult result = service.create(
                request.longUrl(), request.alias(), request.expiresAt(), idempotencyKey);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(LinkDtos.LinkResponse.from(result.link(), baseUrl));
    }

    @GetMapping("/{code}/stats")
    public LinkDtos.LinkStatsResponse stats(@PathVariable String code) {
        return service.stats(code);
    }

    /** Soft-disables a link. Returns 204; subsequent redirects get 410 Gone. */
    @DeleteMapping("/{code}")
    public ResponseEntity<Void> delete(@PathVariable String code) {
        service.disable(code);
        return ResponseEntity.noContent().build();
    }
}
