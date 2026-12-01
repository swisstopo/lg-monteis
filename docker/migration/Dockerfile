# ── Migration image ────────────────────────────────────────────────────────────
# Bakes the versioned schema SQL files into the stock flyway/flyway image. We migrate
# Postgres only, but the shipped image bundles every DB driver (cassandra, couchbase,
# mongo, mssql, aws, gcp, azure) plus their netty/httpcore5/jackson/mssql-jdbc jars,
# which carry HIGH CVEs for code this Job never executes.
# The non-Postgres CVEs are waived by CVE id in the repo-root `.trivyignore`
#
# Seed files (db/seed) are intentionally EXCLUDED — this is a prod-safe image: the seed
# truncates the tables and runs only locally and in Testcontainers.
# The Job overrides FLYWAY_URL / FLYWAY_USER / FLYWAY_PASSWORD via env; the
# location is fixed to the baked path below.
#
# Base image: flyway/flyway 13.13.0-alpine. NOTE ON VERSION: project practice wants
# the runner version == the flyway-core lg-monteis validated with (Testcontainers +
# jOOQ codegen) — aligned to 13.13.0 in the root pom.
#
# flyway/flyway is a JRE-based image whose default user is root. The migration Jobs'
# pod securityContext forces runAsNonRoot + runAsUser 65532, and readOnlyRootFilesystem:
# true + the emptyDir /tmp mount cover Flyway's temp writes (Flyway must not write
# under /flyway at runtime).
# ─────────────────────────────────────────────────────────────────────────────

# v13.13.0-alpine (comment above FROM statement, otherwise Docker confuses the comment as an arg)
FROM flyway/flyway@sha256:ebea270d71794bf0fd2bd4d0282dd12be324d0efc0a55a81c0f654180591c124

# ── Patch OS packages to clear fixed alpine CVEs ────────────────────────────────
USER root
RUN apk --no-cache -U upgrade

# ── Copy schema-only SQL files ─────────────────────────────────────────────────
# db/schema → /flyway/sql/schema (versioned migrations V__*.sql of the one database monteis)
# db/seed is deliberately NOT copied (Q3 decision: one prod-safe image).
COPY db/schema /flyway/sql/schema

# ── Drop back to a non-root user ────────────────────────────────────────────────
# apk needed root; nothing at runtime does. Reset to 65532 so the image default
# matches the pod securityContext (runAsNonRoot / runAsUser 65532) and is safe if run
# outside the hardened pod. Flyway writes only to /tmp (emptyDir); rootfs is read-only.
USER 65532

# Inherit the flyway/flyway ENTRYPOINT and CMD — Jobs override via env vars:
#   FLYWAY_URL, FLYWAY_USER, FLYWAY_PASSWORD, FLYWAY_LOCATIONS
