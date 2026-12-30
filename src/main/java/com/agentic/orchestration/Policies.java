package com.agentic.orchestration;

import java.util.Locale;
import java.util.Optional;

/** Built-in guardrails used by the SDLC pipeline. */
public final class Policies {

    private Policies() {
    }

    /** No artifact may contain credential-looking material. */
    public static PolicyRule noSecretsInArtifacts() {
        return new PolicyRule() {
            @Override public String name() { return "no-secrets-in-artifacts"; }

            @Override
            public Optional<String> check(StageContext context) {
                for (var entry : context.artifacts().entrySet()) {
                    String content = entry.getValue().toLowerCase(Locale.ROOT);
                    if (content.contains("password=") || content.contains("api_key=")
                            || content.contains("secret=") || content.contains("private key")) {
                        return Optional.of("Artifact '" + entry.getKey()
                                + "' appears to contain credential material");
                    }
                }
                return Optional.empty();
            }
        };
    }

    /** Release gate: test coverage reported by the Testing stage must clear a floor. */
    public static PolicyRule coverageFloor(double minimum) {
        return new PolicyRule() {
            @Override public String name() { return "coverage-floor-" + minimum; }

            @Override
            public Optional<String> check(StageContext context) {
                double coverage = context.get("testCoverage", 0.0);
                if (coverage < minimum) {
                    return Optional.of("Test coverage " + coverage
                            + " is below the required floor " + minimum);
                }
                return Optional.empty();
            }
        };
    }

    /** Change control: a schema change may only proceed with recorded human approval. */
    public static PolicyRule schemaChangeRequiresApproval() {
        return new PolicyRule() {
            @Override public String name() { return "schema-change-requires-approval"; }

            @Override
            public Optional<String> check(StageContext context) {
                boolean schemaChange = context.get("schemaChange", false);
                boolean approved = context.get("schemaChangeApproved", false);
                if (schemaChange && !approved) {
                    return Optional.of("Schema change has no recorded human approval");
                }
                return Optional.empty();
            }
        };
    }
}
