package com.indiaai.tomato.support;

import com.indiaai.tomato.support.ModelClient.Prompt;
import com.indiaai.tomato.support.ModelClient.Reply;
import com.indiaai.tomato.support.ModelFailure.Kind;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Asks one model after the other until one answers. See SPEC-0007. */
@Component
class ModelChain {

    private static final Logger log = LoggerFactory.getLogger(ModelChain.class);

    /** No model answers in less, so a request would only use up the free limit. */
    private static final Duration SHORTEST_TRY = Duration.ofMillis(300);

    record Answer(Model model, Reply reply) {}

    private record Link(Model model, ModelPause pause) {}

    private final ModelClient client;
    private final Duration tryTimeout;
    private final List<Link> links;
    private final InstantSource clock;

    @Autowired
    ModelChain(ModelClient client, SupportProperties settings) {
        this(client, settings, InstantSource.system());
    }

    ModelChain(ModelClient client, SupportProperties settings, InstantSource clock) {
        this.client = client;
        this.clock = clock;
        tryTimeout = settings.tryTimeout();
        links =
                settings.models().stream()
                        .map(model ->
                                new Link(
                                        model,
                                        new ModelPause(settings.pause(), settings.maxPause())))
                        .toList();
    }

    boolean isEmpty() {
        return links.isEmpty();
    }

    /** Empty when every model has failed or is paused, or when the time is over. */
    Optional<Answer> ask(Prompt prompt, Deadline deadline) {
        for (Link link : links) {
            if (!link.pause().isOver(clock.instant())) {
                continue;
            }
            Duration left = deadline.left();
            if (left.compareTo(SHORTEST_TRY) < 0) {
                log.debug("No time left to ask {}", link.model());
                break;
            }
            boolean fullTime = left.compareTo(tryTimeout) >= 0;
            try {
                Reply reply = client.ask(link.model(), prompt, fullTime ? tryTimeout : left);
                link.pause().succeeded();
                log.debug("{} used {} tokens", link.model(), reply.tokens());
                return Optional.of(new Answer(link.model(), reply));
            } catch (ModelFailure failure) {
                logFailure(link.model(), failure);
                // Being silent for a shorter time than allowed is no proof against a model.
                if (failure.kind() != Kind.SILENT || fullTime) {
                    link.pause().failed(clock.instant());
                }
            }
        }
        return Optional.empty();
    }

    private static void logFailure(Model model, ModelFailure failure) {
        if (failure.kind() == Kind.OUR_MISTAKE) {
            log.error(
                    "Model {} refuses our request: {}. Check key, model name and thinking",
                    model,
                    failure.getMessage());
        } else {
            log.warn("Model {} failed: {}", model, failure.getMessage());
        }
    }

    /** The time that all models together may take. */
    record Deadline(long endNanos) {

        static Deadline in(Duration duration) {
            return new Deadline(System.nanoTime() + duration.toNanos());
        }

        Duration left() {
            return Duration.ofNanos(endNanos - System.nanoTime());
        }
    }
}
