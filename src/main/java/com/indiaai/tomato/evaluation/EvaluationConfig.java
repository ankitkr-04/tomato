package com.indiaai.tomato.evaluation;

import com.indiaai.tomato.auth.AccountRepository;
import com.indiaai.tomato.auth.TokenService;
import com.indiaai.tomato.riders.LocationStore;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The hook hands out tokens to anyone. With the flag off none of these beans exist, so the route is
 * unknown rather than forbidden. See SPEC-0008.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(EvaluationConfig.ENABLED)
@EnableConfigurationProperties(EvaluationProperties.class)
class EvaluationConfig {

    static final String ENABLED = "tomato.evaluation.enabled";

    EvaluationConfig() {
        LoggerFactory.getLogger(EvaluationConfig.class)
                .warn(
                        "The evaluation hook is enabled: anyone can create users and get their tokens");
    }

    @Bean
    ActorService actorService(
            AccountRepository accounts,
            LocationStore locations,
            TokenService tokens,
            TransactionTemplate transaction,
            EvaluationProperties properties) {
        return new ActorService(accounts, locations, tokens, transaction, properties);
    }
}
