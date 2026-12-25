package com.indiaai.tomato.support;

import com.indiaai.tomato.orders.OrderQuestions;
import com.indiaai.tomato.orders.OrderStatus;
import com.indiaai.tomato.support.OrderWays.OrderWay;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Which unfinished orders are held up now, and why. */
@Service
class DelayService {

    static final int MAX_ORDERS = 1000;

    record HeldUpOrder(UUID orderId, OrderStatus status, DelayReason reason, long minutesLate) {}

    record Delays(
            Instant asOf,
            int total,
            Map<DelayReason, Long> byReason,
            List<HeldUpOrder> orders,
            boolean truncated) {}

    private final OrderQuestions orders;
    private final OrderWays ways;
    private final Snapshot snapshot;

    DelayService(OrderQuestions orders, OrderWays ways, Snapshot snapshot) {
        this.orders = orders;
        this.ways = ways;
        this.snapshot = snapshot;
    }

    Delays findAll() {
        return snapshot.read(this::readAll);
    }

    private Delays readAll() {
        Instant now = Instant.now();
        List<UUID> unfinished = orders.unfinished(MAX_ORDERS + 1);
        boolean truncated = unfinished.size() > MAX_ORDERS;
        List<HeldUpOrder> heldUp =
                ways.read(truncated ? unfinished.subList(0, MAX_ORDERS) : unfinished).stream()
                        .filter(way -> way.delay().reason() != null)
                        .map(DelayService::toHeldUp)
                        .sorted(Comparator.comparingLong(HeldUpOrder::minutesLate).reversed())
                        .toList();
        Map<DelayReason, Long> byReason =
                heldUp.stream()
                        .collect(
                                Collectors.groupingBy(
                                        HeldUpOrder::reason,
                                        () -> new EnumMap<>(DelayReason.class),
                                        Collectors.counting()));
        return new Delays(now, heldUp.size(), byReason, heldUp, truncated);
    }

    private static HeldUpOrder toHeldUp(OrderWay way) {
        return new HeldUpOrder(
                way.order().id(),
                way.order().status(),
                way.delay().reason(),
                way.delay().minutesLate());
    }
}
