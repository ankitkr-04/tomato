package com.indiaai.tomato.auth;

import com.indiaai.tomato.common.ApiException;
import com.indiaai.tomato.common.ErrorCode;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Component;

/** Hashes and checks passwords, a few at a time: every running hash holds 19 MiB. See SPEC-0001. */
@Component
class PasswordHasher {

    static final int MAX_PARALLEL = 2;
    private static final long MAX_WAIT_MILLIS = 500;

    // Memory and passes are the OWASP minimum. Spring's own default uses less memory.
    private static final int SALT_BYTES = 16;
    private static final int HASH_BYTES = 32;
    private static final int THREADS = 1;
    private static final int MEMORY_KIB = 19 * 1024;
    private static final int PASSES = 2;

    private final Argon2PasswordEncoder encoder =
            new Argon2PasswordEncoder(SALT_BYTES, HASH_BYTES, THREADS, MEMORY_KIB, PASSES);
    private final Semaphore permits = new Semaphore(MAX_PARALLEL);
    private final String unknownUserHash = encoder.encode(UUID.randomUUID().toString());

    String hash(String password) {
        return limited(() -> encoder.encode(password));
    }

    boolean matches(String password, String hash) {
        return limited(() -> encoder.matches(password, hash));
    }

    /** Costs as much as a real check, so response times do not reveal which usernames exist. */
    void checkUnknownUser(String password) {
        matches(password, unknownUserHash);
    }

    <T> T limited(Supplier<T> work) {
        if (!acquire()) {
            throw new ApiException(ErrorCode.BUSY);
        }
        try {
            return work.get();
        } finally {
            permits.release();
        }
    }

    private boolean acquire() {
        try {
            return permits.tryAcquire(MAX_WAIT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
