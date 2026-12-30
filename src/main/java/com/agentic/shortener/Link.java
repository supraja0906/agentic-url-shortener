package com.agentic.shortener;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

/**
 * A shortened link. {@code code} is either generated or a caller-chosen custom alias.
 * Deletion is a soft-disable ({@code enabled=false}) so analytics history is preserved
 * and the code is never silently reused for a different destination.
 */
@Entity
@Table(name = "links",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_links_code", columnNames = "code"),
                @UniqueConstraint(name = "uk_links_idempotency_key", columnNames = "idempotency_key")
        },
        indexes = @Index(name = "idx_links_code", columnList = "code"))
public class Link {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 32)
    private String code;

    @Column(nullable = false, length = 2048)
    private String longUrl;

    @Column(nullable = false)
    private Instant createdAt;

    /** Null means the link never expires. */
    private Instant expiresAt;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(nullable = false)
    private long clickCount = 0;

    private Instant lastAccessedAt;

    /**
     * Client-supplied idempotency key for safe create retries. The unique constraint is
     * the real guard; the service-level check just turns a replay into a clean response.
     */
    @Column(name = "idempotency_key", length = 128)
    private String idempotencyKey;

    protected Link() {
        // JPA
    }

    public Link(String code, String longUrl, Instant createdAt, Instant expiresAt, String idempotencyKey) {
        this.code = code;
        this.longUrl = longUrl;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.idempotencyKey = idempotencyKey;
    }

    public boolean isExpired(Instant now) {
        return expiresAt != null && !expiresAt.isAfter(now);
    }

    public Long getId() { return id; }
    public String getCode() { return code; }
    public String getLongUrl() { return longUrl; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public long getClickCount() { return clickCount; }
    public Instant getLastAccessedAt() { return lastAccessedAt; }
    public String getIdempotencyKey() { return idempotencyKey; }
}
