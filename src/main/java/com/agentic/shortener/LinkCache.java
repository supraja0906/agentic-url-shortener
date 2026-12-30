package com.agentic.shortener;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cache-aside cache for the redirect hot path: the service checks the cache first and
 * only loads from the database on a miss. Entries are evicted on disable so a disabled
 * link stops redirecting immediately.
 *
 * <p>Trade-off, stated openly: this is a per-instance in-memory cache. It is correct for
 * a single instance; a multi-instance deployment would move this behind Redis (or accept
 * short TTL staleness) so evictions propagate. Expiry is still checked per request
 * against the cached {@code expiresAt}, so cached entries never outlive their link.
 */
@Component
public class LinkCache {

    /** Immutable snapshot of what the redirect path needs. */
    public record CachedLink(String longUrl, Instant expiresAt, boolean enabled) {
    }

    private final ConcurrentHashMap<String, CachedLink> cache = new ConcurrentHashMap<>();

    public Optional<CachedLink> get(String code) {
        return Optional.ofNullable(cache.get(code));
    }

    public void put(String code, CachedLink link) {
        cache.put(code, link);
    }

    public void evict(String code) {
        cache.remove(code);
    }

    int size() {
        return cache.size();
    }
}
