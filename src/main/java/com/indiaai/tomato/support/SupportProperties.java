package com.indiaai.tomato.support;

import java.net.URI;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/** See SPEC-0007. A wrong list of providers stops the start, instead of failing at a question. */
@ConfigurationProperties("tomato.support")
record SupportProperties(
        List<String> providers,
        Provider gemini,
        Provider openai,
        Duration deadline,
        Duration nextModelAfter,
        int maxConcurrentCalls,
        Duration pause,
        Duration maxPause,
        int maxAnswerTokens,
        Duration findRider,
        Duration pickup,
        Duration paymentWait,
        ZoneId timeZone) {

    private static final String GEMINI = "gemini";
    private static final String OPENAI = "openai";

    /** Stands for the fixed text, which needs no model. */
    private static final String NONE = "none";

    /** Anything that understands the chat format of OpenAI. */
    record Provider(String baseUrl, String apiKey, List<String> models, String thinking) {

        Provider {
            models = models == null ? List.of() : clean(models);
        }

        /** The generated text would contain the key. */
        @Override
        public String toString() {
            return "Provider[baseUrl=" + baseUrl + ", models=" + models + "]";
        }
    }

    SupportProperties {
        providers =
                providers == null
                        ? List.of()
                        : clean(providers).stream()
                                .map(name -> name.toLowerCase(Locale.ROOT))
                                .toList();
        requireUsable(providers);
        requirePositive(deadline, "deadline");
        requirePositive(nextModelAfter, "next-model-after");
        require(maxConcurrentCalls > 0, "max-concurrent-calls must be positive");
        requirePositive(pause, "pause");
        require(
                maxPause != null && maxPause.compareTo(pause) >= 0,
                "max-pause must not be shorter than pause");
        require(maxAnswerTokens > 0, "max-answer-tokens must be positive");
        requirePositive(findRider, "find-rider");
        requirePositive(pickup, "pickup");
        requirePositive(paymentWait, "payment-wait");
        require(timeZone != null, "time-zone must be set");
        for (String name : providers) {
            if (!name.equals(NONE)) {
                requireComplete(name, name.equals(GEMINI) ? gemini : openai);
            }
        }
    }

    /** All models in the order in which they are asked. */
    List<Model> models() {
        List<Model> models = new ArrayList<>();
        for (String name : providers) {
            if (!name.equals(NONE)) {
                Provider provider = name.equals(GEMINI) ? gemini : openai;
                URI url = URI.create(provider.baseUrl() + "/chat/completions");
                for (String model : provider.models()) {
                    models.add(new Model(model, url, provider.apiKey(), provider.thinking()));
                }
            }
        }
        return List.copyOf(models);
    }

    boolean hasFixedText() {
        return providers.contains(NONE);
    }

    private static void requireUsable(List<String> providers) {
        require(!providers.isEmpty(), "providers is empty. Name gemini, openai or none");
        Set<String> seen = new HashSet<>();
        for (String name : providers) {
            require(
                    Set.of(GEMINI, OPENAI, NONE).contains(name),
                    "providers knows gemini, openai and none, not '" + name + "'");
            require(seen.add(name), "providers names " + name + " twice");
        }
        require(
                !seen.contains(NONE) || providers.getLast().equals(NONE),
                "providers may name none only at the end, because the fixed text always answers");
    }

    private static void requireComplete(String name, Provider provider) {
        require(
                provider != null && StringUtils.hasText(provider.baseUrl()),
                name + ".base-url must be set");
        require(
                StringUtils.hasText(provider.apiKey()),
                "providers names "
                        + name
                        + ", so TOMATO_"
                        + name.toUpperCase(Locale.ROOT)
                        + "_API_KEY must be set");
        require(
                !provider.models().isEmpty(),
                "providers names "
                        + name
                        + ", so TOMATO_"
                        + name.toUpperCase(Locale.ROOT)
                        + "_MODELS must name a model");
    }

    private static List<String> clean(List<String> values) {
        return values.stream().map(String::strip).filter(value -> !value.isEmpty()).toList();
    }

    private static void requirePositive(Duration duration, String setting) {
        require(duration != null && duration.isPositive(), setting + " must be positive");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException("tomato.support." + message);
        }
    }
}
