package com.indiaai.tomato.support;

import com.indiaai.tomato.support.Facts.OrderFacts;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The part of {@link AnswerCheck} for numbers. It is not enough that a number is somewhere in the
 * facts: "6 minutes late" must not become "arrives in 6 minutes".
 */
final class AnswerNumbers {

    private static final Map<String, Integer> WORDS =
            Map.ofEntries(
                    Map.entry("zero", 0),
                    Map.entry("one", 1),
                    Map.entry("two", 2),
                    Map.entry("three", 3),
                    Map.entry("four", 4),
                    Map.entry("five", 5),
                    Map.entry("six", 6),
                    Map.entry("seven", 7),
                    Map.entry("eight", 8),
                    Map.entry("nine", 9),
                    Map.entry("ten", 10),
                    Map.entry("eleven", 11),
                    Map.entry("twelve", 12),
                    Map.entry("fifteen", 15),
                    Map.entry("twenty", 20),
                    Map.entry("thirty", 30),
                    Map.entry("forty", 40),
                    Map.entry("fifty", 50));

    private static final Pattern COUNTED_WORD =
            Pattern.compile(
                    "\\b("
                            + String.join("|", new TreeSet<>(WORDS.keySet()))
                            + ")(?= (more |other |unfinished |open )*(minutes?|mins?|hours?|hrs?|km|kilomet\\w+|riders?|orders?|offers?)\\b)");

    private static final Pattern DATE =
            Pattern.compile(
                    "\\b(\\d{1,2}) (jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\b");

    private static final Pattern CLOCK =
            Pattern.compile(
                    "\\b(\\d{1,2}):(\\d{2})(?::\\d{2})?\\b(?: ?([ap])\\.?m\\b)?|\\b(\\d{1,2}) ?([ap])\\.?m\\b");

    private static final Pattern ARRIVAL_BEFORE =
            Pattern.compile(
                    "\\b((will|should|expected to|estimated to)( \\w+){0,2} (arrive|be delivered|reach|be there|be with|get|come)"
                            + "|arriving|arrives|(arrival|delivery)(?= (time|is|at|around)\\b)|expected|estimated)"
                            + "( \\w+){0,6},? ?$");
    private static final Pattern OLD_PLAN_BEFORE =
            Pattern.compile(
                    "\\b(promised|planned|originally|should have|was expected|scheduled)\\b[^.]*$");

    private static final Pattern DURATION =
            Pattern.compile(
                    "\\b(?:(\\d+) ?(?:hours?|hrs?)(?:,? (?:and )?)?)?(\\d+(?:\\.\\d+)?)[ -]?(?:minutes?|mins?)\\b"
                            + "|\\b(\\d+) ?(?:hours?|hrs?)\\b");
    private static final Pattern LATE_BEFORE =
            Pattern.compile(
                    "\\b(late|delayed|delay|behind)( schedule)?( by| of| is)?( about| around| roughly)? $");
    private static final Pattern LATE_AFTER =
            Pattern.compile("^ (late|later|behind|delayed|delay|overdue|of delay)\\b");
    private static final Pattern LEFT_BEFORE =
            Pattern.compile(
                    "\\b(in|within)( about| around| approximately| roughly| another| the next| just)* $");
    private static final Pattern LEFT_AFTER =
            Pattern.compile("^ (away|left|remaining|from now|to go)\\b");

    private static final Pattern DISTANCE =
            Pattern.compile("\\b(\\d+(?:\\.\\d+)?) ?(km|kilomet\\w+)\\b");
    private static final Pattern AMOUNT =
            Pattern.compile(
                    "(?:₹|\\brs\\.?|\\binr|\\brupees)\\s?(\\d[\\d,]*(?:\\.\\d+)?)|\\b(\\d[\\d,]*(?:\\.\\d+)?) ?(?:rupees|rs|inr)\\b");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)*");

    private final Facts facts;
    private String text;

    private AnswerNumbers(String text, Facts facts) {
        this.text = text;
        this.facts = facts;
    }

    static boolean areKnown(String text, Facts facts) {
        String digits =
                COUNTED_WORD
                        .matcher(
                                text.replaceAll("\\bhalf an hour\\b", "30 minutes")
                                        .replaceAll("\\ban hour\\b", "1 hour"))
                        .replaceAll(word -> String.valueOf(WORDS.get(word.group(1))));
        return new AnswerNumbers(digits, facts).areKnown();
    }

    /** Each kind is taken out of the text, so that the last step sees only what is left. */
    private boolean areKnown() {
        return allAre(DATE, this::isKnownDate)
                && allAre(CLOCK, this::isRightClock)
                && allAre(DURATION, this::isRightDuration)
                && allAre(DISTANCE, this::isRightDistance)
                && allAre(AMOUNT, this::isRightAmount)
                && allAre(NUMBER, this::isKnownCount);
    }

    private interface Test {
        boolean of(MatchResult found, String before, String after);
    }

    private boolean allAre(Pattern pattern, Test test) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            if (!test.of(
                    matcher.toMatchResult(),
                    text.substring(0, matcher.start()),
                    text.substring(matcher.end()))) {
                return false;
            }
        }
        text = matcher.replaceAll(" ");
        return true;
    }

    private Stream<String> times() {
        OrderFacts order = facts.order();
        Stream<String> ofOthers =
                facts.recentOrders() == null
                        ? Stream.of()
                        : facts.recentOrders().stream().map(Facts.RecentOrderFacts::placedAt);
        return Stream.concat(
                Stream.of(
                                facts.now(),
                                order.since(),
                                order.placedAt(),
                                order.acceptedAt(),
                                order.readyAt(),
                                order.pickedUpAt(),
                                order.deliveredAt(),
                                facts.arrival().clockTime(),
                                facts.delay().promisedAt(),
                                facts.payment().paidAt())
                        .filter(time -> time != null),
                ofOthers);
    }

    private boolean isKnownDate(MatchResult date, String before, String after) {
        String written = date.group(1) + " " + date.group(2);
        return times().anyMatch(time -> time.toLowerCase(Locale.ROOT).startsWith(written));
    }

    private boolean isRightClock(MatchResult found, String before, String after) {
        OrderFacts order = facts.order();
        String sentence = before.substring(before.lastIndexOf(". ") + 1);
        if (ARRIVAL_BEFORE.matcher(sentence).find() && !OLD_PLAN_BEFORE.matcher(sentence).find()) {
            String arrival =
                    order.deliveredAt() == null ? facts.arrival().clockTime() : order.deliveredAt();
            return isSame(found, arrival);
        }
        // Two true times must not change places either.
        Map<String, String> timeAfterWord =
                Stream.of(
                                Map.entry("picked", text(order.pickedUpAt())),
                                Map.entry("ready", text(order.readyAt())),
                                Map.entry("delivered", text(order.deliveredAt())))
                        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        Matcher event =
                Pattern.compile(
                                "\\b(picked|ready|delivered)( (?!at|since|around)\\w+){0,4} (at|since|around) $")
                        .matcher(sentence);
        if (event.find() && !OLD_PLAN_BEFORE.matcher(sentence).find()) {
            return isSame(found, timeAfterWord.get(event.group(1)));
        }
        return times().anyMatch(time -> isSame(found, time));
    }

    private static String text(String timeOrNull) {
        return timeOrNull == null ? "" : timeOrNull;
    }

    /** "7:42", "7:42 pm" and "19:42" are the same time, "7:42 am" is not. */
    private static boolean isSame(MatchResult found, String timeOrNull) {
        if (timeOrNull == null || timeOrNull.length() < 5) {
            return false;
        }
        String clock = timeOrNull.substring(timeOrNull.length() - 5);
        int hour = Integer.parseInt(clock.substring(0, 2));
        int minute = Integer.parseInt(clock.substring(3));
        boolean hasMinutes = found.group(1) != null;
        int writtenHour = Integer.parseInt(hasMinutes ? found.group(1) : found.group(4));
        int writtenMinute = hasMinutes ? Integer.parseInt(found.group(2)) : 0;
        String half = hasMinutes ? found.group(3) : found.group(5);
        if (writtenMinute != minute) {
            return false;
        }
        if (half == null) {
            return writtenHour == hour || (writtenHour < 12 && writtenHour == hour % 12);
        }
        return writtenHour % 12 == hour % 12 && half.equals(hour < 12 ? "a" : "p");
    }

    private boolean isRightDuration(MatchResult found, String before, String after) {
        BigDecimal minutes =
                found.group(3) != null
                        ? hours(found.group(3))
                        : new BigDecimal(found.group(2)).add(hours(found.group(1)));
        if (LATE_BEFORE.matcher(before).find() || LATE_AFTER.matcher(after).find()) {
            return isSame(minutes, facts.delay().minutesLate());
        }
        if (LEFT_BEFORE.matcher(before).find() || LEFT_AFTER.matcher(after).find()) {
            return isSame(minutes, facts.arrival().minutesLeft());
        }
        Set<Long> known = new HashSet<>();
        known.add(facts.arrival().minutesLeft());
        known.add(facts.delay().minutesLate());
        known.add(facts.arrival().riderPositionAgeMinutes());
        if (facts.delay().minutesOver() != null) {
            known.add(facts.delay().minutesOver().kitchen());
            known.add(facts.delay().minutesOver().findRider());
            known.add(facts.delay().minutesOver().pickup());
            known.add(facts.delay().minutesOver().ride());
        }
        return known.stream().anyMatch(value -> isSame(minutes, value));
    }

    private static BigDecimal hours(String digitsOrNull) {
        return digitsOrNull == null
                ? BigDecimal.ZERO
                : new BigDecimal(digitsOrNull).multiply(BigDecimal.valueOf(60));
    }

    private static boolean isSame(BigDecimal value, Long factOrNull) {
        return factOrNull != null && value.compareTo(BigDecimal.valueOf(factOrNull)) == 0;
    }

    private boolean isRightDistance(MatchResult found, String before, String after) {
        Double distance = facts.arrival().riderDistanceKm();
        if (distance == null) {
            return false;
        }
        BigDecimal written = new BigDecimal(found.group(1));
        BigDecimal known = BigDecimal.valueOf(distance);
        return written.compareTo(known) == 0
                || written.compareTo(known.setScale(0, RoundingMode.HALF_UP)) == 0;
    }

    private boolean isRightAmount(MatchResult found, String before, String after) {
        String digits = found.group(1) == null ? found.group(2) : found.group(1);
        BigDecimal written = new BigDecimal(digits.replace(",", ""));
        Stream<String> ofOthers =
                facts.recentOrders() == null
                        ? Stream.of()
                        : facts.recentOrders().stream().map(Facts.RecentOrderFacts::total);
        return Stream.concat(Stream.of(facts.order().total()), ofOthers)
                .map(amount -> new BigDecimal(amount.substring(amount.indexOf(' ') + 1)))
                .anyMatch(amount -> amount.compareTo(written) == 0);
    }

    /** Whatever number is left can only count orders or riders. */
    private boolean isKnownCount(MatchResult found, String before, String after) {
        Set<String> counts = new HashSet<>();
        counts.add(String.valueOf(facts.order().otherUnfinishedOrders()));
        if (facts.riderSearch() != null) {
            counts.add(String.valueOf(facts.riderSearch().ridersAsked()));
            counts.add(String.valueOf(facts.riderSearch().ridersWhoLetItPass()));
        }
        if (facts.recentOrders() != null) {
            counts.add(String.valueOf(facts.recentOrders().size()));
        }
        return counts.contains(found.group());
    }
}
