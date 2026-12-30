package com.agentic.shortener;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.Instant;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Core shortener business logic: validation, alias rules, idempotent create,
 * cache-aside redirect resolution, stats, and soft-disable.
 */
@Service
public class LinkService {

    private static final Pattern ALIAS_PATTERN = Pattern.compile("[A-Za-z0-9_-]{3,32}");

    /** Words that would collide with application routes or look like system paths. */
    private static final Set<String> RESERVED = Set.of(
            "api", "actuator", "health", "info", "links", "admin", "login", "logout",
            "static", "assets", "favicon.ico", "robots.txt", "error", "orchestration");

    private static final int MAX_GENERATION_ATTEMPTS = 5;

    private final LinkRepository repository;
    private final CodeGenerator codeGenerator;
    private final LinkCache cache;
    private final ClickRecorder clickRecorder;

    public LinkService(LinkRepository repository, CodeGenerator codeGenerator,
                       LinkCache cache, ClickRecorder clickRecorder) {
        this.repository = repository;
        this.codeGenerator = codeGenerator;
        this.cache = cache;
        this.clickRecorder = clickRecorder;
    }

    /** Result of a create call; {@code replayed} marks an idempotency-key replay. */
    public record CreateResult(Link link, boolean replayed) {
    }

    @Transactional
    public CreateResult create(String longUrl, String alias, Instant expiresAt, String idempotencyKey) {
        validateUrl(longUrl);
        if (expiresAt != null && !expiresAt.isAfter(Instant.now())) {
            throw ApiException.badRequest("INVALID_EXPIRY", "expiresAt must be in the future");
        }

        // Idempotency: a retry with the same key returns the original link instead of
        // creating a duplicate. The DB unique constraint backs this up under races.
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            var existing = repository.findByIdempotencyKey(idempotencyKey);
            if (existing.isPresent()) {
                return new CreateResult(existing.get(), true);
            }
        }

        if (alias != null && !alias.isBlank()) {
            validateAlias(alias);
            if (repository.existsByCode(alias)) {
                throw ApiException.conflict("Alias '" + alias + "' is already taken");
            }
            return new CreateResult(save(new Link(alias, longUrl, Instant.now(), expiresAt, idempotencyKey)), false);
        }

        // Generated code: retry on the (rare) collision; the unique constraint decides.
        for (int attempt = 0; attempt < MAX_GENERATION_ATTEMPTS; attempt++) {
            String code = codeGenerator.generate();
            if (RESERVED.contains(code.toLowerCase()) || repository.existsByCode(code)) {
                continue;
            }
            try {
                return new CreateResult(save(new Link(code, longUrl, Instant.now(), expiresAt, idempotencyKey)), false);
            } catch (DataIntegrityViolationException collision) {
                // Lost a race for this code; generate another.
            }
        }
        throw ApiException.conflict("Could not allocate a unique short code, please retry");
    }

    private Link save(Link link) {
        try {
            return repository.saveAndFlush(link);
        } catch (DataIntegrityViolationException e) {
            // Concurrent create of the same alias: the constraint is the arbiter -> 409.
            throw ApiException.conflict("Alias '" + link.getCode() + "' is already taken");
        }
    }

    /**
     * Resolves a code to its destination for redirect, recording the click
     * asynchronously. Unknown code -> 404; disabled or expired -> 410 Gone
     * (the link existed, which is more truthful than pretending it never did).
     */
    public String resolveForRedirect(String code) {
        LinkCache.CachedLink cached = cache.get(code).orElseGet(() -> loadAndCache(code));
        if (!cached.enabled()) {
            throw ApiException.gone("Link '" + code + "' has been disabled");
        }
        if (cached.expiresAt() != null && !cached.expiresAt().isAfter(Instant.now())) {
            throw ApiException.gone("Link '" + code + "' has expired");
        }
        clickRecorder.record(code);
        return cached.longUrl();
    }

    private LinkCache.CachedLink loadAndCache(String code) {
        Link link = repository.findByCode(code)
                .orElseThrow(() -> ApiException.notFound("No link found for code '" + code + "'"));
        LinkCache.CachedLink cached =
                new LinkCache.CachedLink(link.getLongUrl(), link.getExpiresAt(), link.isEnabled());
        cache.put(code, cached);
        return cached;
    }

    @Transactional(readOnly = true)
    public LinkDtos.LinkStatsResponse stats(String code) {
        Link link = repository.findByCode(code)
                .orElseThrow(() -> ApiException.notFound("No link found for code '" + code + "'"));
        return new LinkDtos.LinkStatsResponse(link.getCode(), link.getLongUrl(), link.getClickCount(),
                link.getCreatedAt(), link.getExpiresAt(), link.getLastAccessedAt(),
                link.isEnabled(), link.isExpired(Instant.now()));
    }

    /** Soft-disable: the row (and its analytics) stay; redirects stop immediately. */
    @Transactional
    public void disable(String code) {
        Link link = repository.findByCode(code)
                .orElseThrow(() -> ApiException.notFound("No link found for code '" + code + "'"));
        link.setEnabled(false);
        repository.save(link);
        cache.evict(code);
    }

    private void validateUrl(String longUrl) {
        URI uri;
        try {
            uri = URI.create(longUrl.trim());
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("INVALID_URL", "longUrl is not a valid URL");
        }
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw ApiException.badRequest("INVALID_URL", "longUrl must use http or https");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw ApiException.badRequest("INVALID_URL", "longUrl must contain a host");
        }
    }

    private void validateAlias(String alias) {
        if (!ALIAS_PATTERN.matcher(alias).matches()) {
            throw ApiException.badRequest("INVALID_ALIAS",
                    "alias must be 3-32 characters of letters, digits, '-' or '_'");
        }
        if (RESERVED.contains(alias.toLowerCase())) {
            throw ApiException.badRequest("RESERVED_ALIAS", "alias '" + alias + "' is reserved");
        }
    }
}
