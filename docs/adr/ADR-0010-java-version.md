---
id: ADR-0010
title: Java 27, with Java 25 LTS as fallback
type: adr
status: proposed
visibility: public
summary: Use Java 27 on Spring Boot 4.2; a smoke test passed on both 27 and 25, so switching back is a one-line change.
code: [build.gradle]
tests: []
related: [ADR-0003]
supersedes: []
superseded_by: []
---

# Context

Java 27 is a non-LTS release. Java 25 is the current LTS. Spring Boot 4.2 supports both. The project uses no preview features and needs nothing that exists only in 27.

# Decision

We propose to stay on Java 27, as the build is configured today, and to keep the source compatible with Java 25.

# Alternatives considered

| Option | Benefits | Why not chosen |
|---|---|---|
| Java 25 LTS | Longer support, wider tool testing | Valid fallback; no problem on 27 was found that requires it |

# Consequences

- Java 27 stops receiving updates when Java 28 is released, which matters only if the deployment lives on.
- Libraries that read bytecode are more likely to lag behind 27 than 25.

# Enforcement and verification

A smoke test on 2026-12-22 ran the same code on both versions with Spring Boot 4.2.1: compile, web, security, JDBC, Flyway, a Testcontainers test on `postgres:19`, Mockito mocks of a final class and a Spring bean, and OpenAPI. All 6 tests passed on each. A container image based on Eclipse Temurin 27 also built, started and reached PostgreSQL.

Fallback: change the toolchain version in `build.gradle` and the image tags.

# Open questions

- Final choice between 27 and 25.

# History

- 2026-12-22: proposed. Not approved.
