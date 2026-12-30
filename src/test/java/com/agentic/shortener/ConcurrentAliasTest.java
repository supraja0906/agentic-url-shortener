package com.agentic.shortener;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Ten threads race for the same custom alias. Exactly one may win; the database
 * unique constraint is the arbiter and the rest must get a clean conflict,
 * never a duplicate or an unexpected exception.
 */
@SpringBootTest
class ConcurrentAliasTest {

    @Autowired
    private LinkService service;

    @Test
    void exactlyOneConcurrentAliasCreateWins() throws Exception {
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                try {
                    service.create("https://example.com/race", "racealias", null, null);
                    return "CREATED";
                } catch (ApiException e) {
                    return e.getErrorCode();
                }
            }));
        }
        start.countDown();
        List<String> outcomes = new ArrayList<>();
        for (Future<String> future : futures) {
            outcomes.add(future.get());
        }
        pool.shutdown();

        assertThat(outcomes.stream().filter("CREATED"::equals).count()).isEqualTo(1);
        assertThat(outcomes.stream().filter("CONFLICT"::equals).count())
                .isEqualTo(threads - 1);
    }
}
