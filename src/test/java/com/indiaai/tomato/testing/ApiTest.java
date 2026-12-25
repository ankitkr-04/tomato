package com.indiaai.tomato.testing;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/** The whole application over real HTTP, on PostgreSQL 19, with the evaluation hook enabled. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@AutoConfigureRestTestClient
@Import({TestDatabase.class, TestUsers.class})
public @interface ApiTest {

    // The values of application-test.yaml, for tests that sign something or log in themselves.
    String SECRET = "test-secret-with-more-than-32-bytes";
    String WEBHOOK_SECRET = "test-webhook-secret";
    String ADMIN = "root.admin";
    String ADMIN_PASSWORD = "correct horse battery";
}
