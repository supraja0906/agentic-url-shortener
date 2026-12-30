package com.agentic.shortener;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;

/**
 * Generates random Base62 short codes. Random (rather than sequential) codes do not
 * leak creation order or total link count, and are not trivially enumerable.
 * 7 characters of Base62 gives ~3.5 trillion combinations; collisions are handled by
 * the caller retrying against the unique constraint.
 */
@Component
public class CodeGenerator {

    static final String ALPHABET =
            "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    static final int CODE_LENGTH = 7;

    private final SecureRandom random = new SecureRandom();

    public String generate() {
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }
}
