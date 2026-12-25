package com.indiaai.tomato.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("fast")
class SupportPropertiesTests {

    private static final SupportProperties.Provider GEMINI =
            new SupportProperties.Provider(
                    "http://gemini", "g-key", List.of("g-1", " g-2 ", ""), "minimal");
    private static final SupportProperties.Provider OPENAI =
            new SupportProperties.Provider("http://openai", "o-key", List.of("o-1"), "none");
    private static final SupportProperties.Provider EMPTY =
            new SupportProperties.Provider("http://unused", "", List.of(""), "");

    @ParameterizedTest(name = "{0} -> {1}, fixed text {2}")
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
                    none               | ''          | true
                    gemini,none        | g-1 g-2     | true
                    gemini             | g-1 g-2     | false
                    gemini,openai,none | g-1 g-2 o-1 | true
                    openai,gemini,none | o-1 g-1 g-2 | true
                    Gemini, NONE       | g-1 g-2     | true
                    """)
    void asksInTheOrderOfTheLists(String providers, String models, boolean fixedText) {
        SupportProperties settings = settings(providers, GEMINI, OPENAI);

        assertThat(String.join(" ", settings.models().stream().map(Model::name).toList()))
                .isEqualTo(models);
        assertThat(settings.hasFixedText()).isEqualTo(fixedText);
    }

    @Test
    void eachModelHasTheAddressKeyAndThinkingOfItsProvider() {
        Model last = settings("gemini,openai,none", GEMINI, OPENAI).models().getLast();

        assertThat(last.url()).hasToString("http://openai/chat/completions");
        assertThat(last.apiKey()).isEqualTo("o-key");
        assertThat(last.thinking()).isEqualTo("none");
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
                    ''                 | providers is empty
                    gemni,none         | not 'gemni'
                    gemini,gemini,none | gemini twice
                    none,none          | none twice
                    none,gemini        | none only at the end
                    openai,none        | TOMATO_OPENAI_API_KEY must be set
                    """)
    void refusesAWrongListWithAClearMessage(String providers, String message) {
        assertThatThrownBy(() -> settings(providers, GEMINI, EMPTY))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("tomato.support.")
                .hasMessageContaining(message);
    }

    @Test
    void refusesAProviderWithoutModels() {
        SupportProperties.Provider withoutModels =
                new SupportProperties.Provider("http://gemini", "g-key", List.of(), "minimal");

        assertThatThrownBy(() -> settings("gemini", withoutModels, EMPTY))
                .hasMessageContaining("TOMATO_GEMINI_MODELS must name a model");
    }

    @Test
    void anUnusedProviderMayBeIncomplete() {
        assertThat(settings("none", EMPTY, EMPTY).models()).isEmpty();
    }

    @Test
    void neverPrintsAKey() {
        SupportProperties settings = settings("gemini,openai,none", GEMINI, OPENAI);

        assertThat(settings.toString() + settings.models()).doesNotContain("g-key", "o-key");
    }

    private static SupportProperties settings(
            String providers,
            SupportProperties.Provider gemini,
            SupportProperties.Provider openai) {
        return new SupportProperties(
                List.of(providers.split(",", -1)),
                gemini,
                openai,
                Duration.ofSeconds(6),
                Duration.ofMillis(2500),
                10,
                Duration.ofSeconds(30),
                Duration.ofMinutes(10),
                300,
                Duration.ofMinutes(2),
                Duration.ofMinutes(10),
                Duration.ofMinutes(5),
                ZoneId.of("Asia/Kolkata"));
    }
}
