package com.indiaai.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.ResolvableType;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.ClassUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Finds mistakes in the settings files within seconds, without starting the application. Spring
 * Boot itself ignores a misspelled key silently.
 */
@Tag("fast")
class ConfigurationFilesTests {

    private static final Pattern MAP = Pattern.compile("java\\.util\\.Map<([^,<>]+),([^,<>]+)>");

    @ParameterizedTest
    @ValueSource(strings = {"application.yaml", "application-local.yaml", "application-test.yaml"})
    void everySettingExistsAndHasAValidValue(String file) throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        Map<String, String> known = knownSettings();
        // Loading already fails on broken syntax and on duplicate keys.
        List<PropertySource<?>> sources =
                new YamlPropertySourceLoader().load(file, new ClassPathResource(file));
        assertThat(sources).isNotEmpty();
        sources.forEach(environment.getPropertySources()::addLast);
        Binder binder = Binder.get(environment);

        for (PropertySource<?> source : sources) {
            for (String key : ((EnumerablePropertySource<?>) source).getPropertyNames()) {
                String setting = known.containsKey(key) ? key : mapThatContains(key, known);
                assertThat(setting).as("Unknown setting in " + file + ": " + key).isNotNull();
                // Fails when the value does not fit the type, for example an enum constant that
                // does not exist.
                binder.bind(setting, Bindable.of(type(known.get(setting))));
            }
        }
    }

    /**
     * A key such as spring.jackson.deserialization.accept-float-as-int is an entry of a documented
     * map.
     */
    private static String mapThatContains(String key, Map<String, String> known) {
        return known.keySet().stream()
                .filter(name ->
                        key.startsWith(name + ".") && known.get(name).startsWith("java.util.Map<"))
                .findFirst()
                .orElse(null);
    }

    private static ResolvableType type(String name) {
        Matcher map = MAP.matcher(name);
        if (map.matches()) {
            return ResolvableType.forClassWithGenerics(
                    Map.class, load(map.group(1)), load(map.group(2)));
        }
        return ResolvableType.forClass(load(name.replaceAll("<.*", "")));
    }

    private static Class<?> load(String name) {
        return ClassUtils.resolveClassName(name, ConfigurationFilesTests.class.getClassLoader());
    }

    private static Map<String, String> knownSettings() throws IOException {
        Map<String, String> settings = new HashMap<>();
        for (URL metadata :
                Collections.list(
                        ConfigurationFilesTests.class
                                .getClassLoader()
                                .getResources("META-INF/spring-configuration-metadata.json"))) {
            try (InputStream content = metadata.openStream()) {
                for (JsonNode property : JsonMapper.shared().readTree(content).path("properties")) {
                    settings.put(
                            property.path("name").stringValue(),
                            property.path("type").stringValue("java.lang.Object"));
                }
            }
        }
        return settings;
    }
}
