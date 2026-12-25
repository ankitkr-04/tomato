package com.indiaai.tomato.support;

import com.indiaai.tomato.support.ModelClient.Prompt;
import com.indiaai.tomato.support.ModelClient.Reply;
import com.indiaai.tomato.support.ModelFailure.Kind;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Asks the models in their order until one answers. A silent one may still answer while the next is
 * asked, and the first usable answer counts. See SPEC-0007.
 */
@Component
class ModelChain {

    private static final Logger log = LoggerFactory.getLogger(ModelChain.class);

    /** No model answers in less, so a request would only use up the free limit. */
    private static final Duration SHORTEST_TRY = Duration.ofMillis(300);

    record Answer(Model model, Reply reply) {}

    private record Link(Model model, ModelPause pause) {}

    private record Try(Link link, CompletableFuture<Reply> reply) {}

    private final ModelClient client;
    private final Duration nextModelAfter;
    private final List<Link> links;
    private final InstantSource clock;

    @Autowired
    ModelChain(ModelClient client, SupportProperties settings) {
        this(client, settings, InstantSource.system());
    }

    ModelChain(ModelClient client, SupportProperties settings, InstantSource clock) {
        this.client = client;
        this.clock = clock;
        nextModelAfter = settings.nextModelAfter();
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
        Round round = new Round(prompt, deadline);
        try {
            return round.run();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } finally {
            round.cancelTheRest();
        }
    }

    /** One question. Only the thread of the caller uses it, except for {@code finished}. */
    private final class Round {

        private final Prompt prompt;
        private final Deadline deadline;
        private final Iterator<Link> waiting = links.iterator();
        private final List<Try> running = new ArrayList<>();
        private final BlockingQueue<Try> finished = new LinkedBlockingQueue<>();
        private Try newest;

        /** When the newest model counts as silent. After that, only the deadline is left. */
        private Deadline patience;

        Round(Prompt prompt, Deadline deadline) {
            this.prompt = prompt;
            this.deadline = deadline;
        }

        Optional<Answer> run() throws InterruptedException {
            askNext();
            while (!running.isEmpty()) {
                Deadline end = patience.isBefore(deadline) ? patience : deadline;
                Try done = finished.poll(end.left().toNanos(), TimeUnit.NANOSECONDS);
                if (done == null) {
                    if (end.equals(deadline)) {
                        log.debug("No time left, {} still silent", running.size());
                        return Optional.empty();
                    }
                    // The next caller should not wait for it. If it answers after all, it counts.
                    failed(newest, ModelFailure.silent());
                    askNext();
                    continue;
                }
                running.remove(done);
                try {
                    Reply reply = ModelClient.result(done.reply());
                    done.link().pause().succeeded();
                    log.debug("{} used {} tokens", done.link().model(), reply.tokens());
                    return Optional.of(new Answer(done.link().model(), reply));
                } catch (ModelFailure failure) {
                    failed(done, failure);
                }
                // If an older one fails, the newest still has its time.
                if (done.equals(newest)) {
                    askNext();
                }
            }
            return Optional.empty();
        }

        private void askNext() {
            patience = deadline;
            while (waiting.hasNext()) {
                Link link = waiting.next();
                if (!link.pause().isOver(clock.instant())) {
                    continue;
                }
                if (deadline.left().compareTo(SHORTEST_TRY) < 0) {
                    log.debug("No time left to ask {}", link.model());
                    return;
                }
                Try next = new Try(link, client.ask(link.model(), prompt));
                newest = next;
                running.add(next);
                patience = Deadline.in(nextModelAfter);
                var _ = next.reply().whenComplete((_, _) -> finished.add(next));
                return;
            }
        }

        private void failed(Try failed, ModelFailure failure) {
            Model model = failed.link().model();
            failed.link().pause().failed(clock.instant());
            if (failure.kind() == Kind.OUR_MISTAKE) {
                log.error(
                        "Model {} refuses our request: {}. Check key, model name and thinking",
                        model,
                        failure.getMessage());
            } else {
                log.warn("Model {} failed: {}", model, failure.getMessage());
            }
        }

        void cancelTheRest() {
            running.forEach(one -> one.reply().cancel(true));
        }
    }

    /** A moment until which something may take. */
    record Deadline(long endNanos) {

        static Deadline in(Duration duration) {
            return new Deadline(System.nanoTime() + duration.toNanos());
        }

        Duration left() {
            return Duration.ofNanos(endNanos - System.nanoTime());
        }

        boolean isBefore(Deadline other) {
            return endNanos - other.endNanos < 0;
        }
    }
}
