package com.agentic.shortener;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;

/** API request/response payloads for the shortener. Records keep them immutable. */
public final class LinkDtos {

    private LinkDtos() {
    }

    /**
     * @param longUrl   destination URL (http/https)
     * @param alias     optional custom alias; generated when absent
     * @param expiresAt optional expiry instant; must be in the future
     */
    public record CreateLinkRequest(
            @NotBlank(message = "longUrl is required")
            @Size(max = 2048, message = "longUrl must be at most 2048 characters")
            String longUrl,
            @Size(max = 32, message = "alias must be at most 32 characters")
            String alias,
            Instant expiresAt) {
    }

    public record LinkResponse(
            String code,
            String shortUrl,
            String longUrl,
            Instant createdAt,
            Instant expiresAt,
            boolean enabled) {

        static LinkResponse from(Link link, String baseUrl) {
            return new LinkResponse(link.getCode(), baseUrl + "/" + link.getCode(),
                    link.getLongUrl(), link.getCreatedAt(), link.getExpiresAt(), link.isEnabled());
        }
    }

    public record LinkStatsResponse(
            String code,
            String longUrl,
            long clickCount,
            Instant createdAt,
            Instant expiresAt,
            Instant lastAccessedAt,
            boolean enabled,
            boolean expired) {
    }

    /** Structured error body returned for every API failure. */
    public record ErrorResponse(String error, String message, Instant timestamp) {
    }
}
