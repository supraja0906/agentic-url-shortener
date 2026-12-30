package com.agentic.shortener;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

public interface LinkRepository extends JpaRepository<Link, Long> {

    Optional<Link> findByCode(String code);

    Optional<Link> findByIdempotencyKey(String idempotencyKey);

    boolean existsByCode(String code);

    /**
     * Atomic click increment. Doing this as a single UPDATE avoids lost updates under
     * concurrent redirects, which a read-modify-write on the entity would suffer.
     */
    @Modifying
    @Transactional
    @Query("update Link l set l.clickCount = l.clickCount + 1, l.lastAccessedAt = :now where l.code = :code")
    int recordClick(@Param("code") String code, @Param("now") Instant now);
}
