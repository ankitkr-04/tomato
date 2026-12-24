package com.indiaai.tomato.auth;

import java.time.Instant;
import java.util.UUID;

/** Who makes the current request, taken only from the verified token. */
public record Caller(UUID id, Role role, Instant tokenExpiresAt) {}
