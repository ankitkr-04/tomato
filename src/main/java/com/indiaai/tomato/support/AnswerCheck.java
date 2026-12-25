package com.indiaai.tomato.support;

import com.indiaai.tomato.support.Facts.RecentOrderFacts;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Decides whether a text of a model may be sent: it must say nothing that the facts do not say. In
 * doubt it refuses, because the fixed text is always right. It understands English only, which is
 * why answers are never in another language. See SPEC-0007.
 */
final class AnswerCheck {

    enum Rule {
        EMPTY,
        TOO_LONG,
        NOT_ENGLISH,
        LINK,
        NUMBER,
        STATUS,
        LATENESS,
        CAUSE,
        PROMISE
    }

    private static final int MAX_LENGTH = 600;

    /**
     * In normal English about half of the words are of this kind; in other languages almost none.
     */
    private static final double ENGLISH_SHARE = 0.25;

    private static final Set<String> ENGLISH_WORDS =
            Set.of(
                    "a", "about", "after", "an", "and", "any", "are", "as", "at", "be", "because",
                    "been", "but", "by", "can", "do", "does", "food", "for", "from", "has", "have",
                    "i", "in", "is", "it", "its", "no", "not", "of", "on", "or", "order", "rider",
                    "should", "than", "that", "the", "there", "this", "to", "was", "we", "were",
                    "will", "with", "yet", "you", "your");

    /** Hindi in Latin letters. Mixed with English words, it would pass the share above. */
    private static final Pattern HINGLISH =
            Pattern.compile(
                    "\\b(hai|hain|aap|aapka|aapki|aapke|apka|apki|mera|meri|nahi|nahin|gaya|gayi|gaye|raha"
                            + "|rahi|rahe|hoga|hogi|chuka|chuki|abhi|kyunki|kyonki|kahan|khana|mein|ko|ka|ki|ke|ho)\\b");

    private static final Pattern LINK =
            Pattern.compile("https?:|www\\.|@|\\b[\\w-]+\\.(com|in|org|net|io|app|co|ly)\\b");

    private static final Pattern REFERRAL =
            Pattern.compile(
                    "\\b(customer (support|service|care)|support (team|agent)|help ?(line|desk)"
                            + "|contact|get in touch|reach out|speak (to|with)"
                            + "|(please|can|could|should|must|may) call|call (the|your|us|our)"
                            + "|compensat\\w*|discount|voucher|coupon|free of charge|for free)\\b");

    private static final Pattern PROMISE =
            Pattern.compile(
                    "\\b(i|we|someone|somebody|they|our team|the team)( am| are)?( will| can| have| could| going to)"
                            + "( now| also| already| gladly| just)*"
                            + " (be )?(cancel|refund|contact|call|check|escalat|inform|notif|updat|look|arrang|send|sent"
                            + "|speed|prioriti|reach|ensure|make sure|fix|help|remind|ask|chang)");

    /** Nothing in our data can say that one of these is the cause. */
    private static final Pattern UNKNOWN_CAUSE =
            Pattern.compile(
                    "\\b(traffic|weather|rain\\w*|storm\\w*|flood\\w*|accidents?|road ?blocks?|strikes?|holidays?"
                            + "|festivals?|busy|demand|rush|technical|shortage|break ?down|broken|punctures?|tyres?|tires?"
                            + "|staff\\w*|short-staffed|lost|wrong address|queues?|crowd\\w*|sick|ill|police)\\b");

    /**
     * Only directly before the cause, or as missing knowledge. "It has not arrived because of
     * traffic" has a "not" as well, but it does name traffic as the cause.
     */
    private static final Pattern CAUSE_DENIED =
            Pattern.compile(
                    "\\b(is|was|are|were) not (\\w+ly )?(because of|due to|caused by|related to|about)"
                            + "|\\bnot (because of|due to|caused by|related to)"
                            + "|\\b(not|never) (\\w+ )?(mention|say|have|know|include|show|record|indicate|list|specify|contain|state)"
                            + "|\\bno (information|record|mention|data|indication|evidence|details)");

    private static final Pattern SOON =
            Pattern.compile(
                    "\\b(soon|shortly|momentarily|any (minute|moment|second)|(a few|a couple of|few|couple) (more )?minutes"
                            + "|almost there|very close|nearly there)\\b");

    /** "Soon" is a claim about the time as well. */
    private static final long SOON_MINUTES = 10;

    private static final String BEFORE_CLAIM_WORDS = "(?: \\w+){0,%d} ?$";

    private static final Pattern NEGATED_BEFORE =
            Pattern.compile(
                    "(\\b(not|never|no|nor|neither)"
                            + BEFORE_CLAIM_WORDS.formatted(3)
                            + ")|(\\b(cannot|not) (say|confirm|state|claim|mark|true|correct)"
                            + BEFORE_CLAIM_WORDS.formatted(4)
                            + ")|(\\b(cannot|not) (tell|say|know|estimate|predict|give|have)( you| an| any| the| exact| exactly| yet| information| details| about| on)*"
                            + " (when|how long|if|whether|arrival|time|estimated)"
                            + BEFORE_CLAIM_WORDS.formatted(3)
                            + ")");

    /** Then the clause speaks about later or about a condition, not about now. */
    private static final Pattern NOT_NOW_BEFORE =
            Pattern.compile(
                    "\\b(will|would|should|once|when|until|till|before|after|if|to be|can|cannot|could|may|might|must"
                            + "|whether|unless|as soon as|expected|waiting|ready for)"
                            + BEFORE_CLAIM_WORDS.formatted(4));

    private static final Pattern SENTENCE_END = Pattern.compile("[.!?](?=\\s|$)|[;\\n]");
    private static final Pattern STATEMENT_END =
            Pattern.compile(",|:(?=\\s)| but | however | – | — | - ");

    /** A "not" reaches no further than its own clause. */
    private static final Pattern CLAUSE_END =
            Pattern.compile(STATEMENT_END.pattern() + "| and | because | although | while | so ");

    private enum Meaning {
        ASSERTED,
        NEGATED,
        NOT_NOW
    }

    /** Whether a claim is true for these facts. */
    private interface Truth {
        boolean of(View view);
    }

    /** {@code alsoLater}: wrong as a promise too, such as a refund that is not due. */
    private record Claim(Rule rule, Pattern pattern, boolean alsoLater, Truth truth) {}

    private static final List<Claim> CLAIMS =
            List.of(
                    status(
                            "(?<!being )delivered|(has|have) arrived|arrived (at|with) you\\w*"
                                    + "|you (have |already )*(got|received) (your|the) (order|food)",
                            View::delivered),
                    status(
                            "on (its|the|their|his|her) way(?! to (the restaurant|pick|collect|get))"
                                    + "|out for delivery|en route(?! to the restaurant)|being delivered|in transit"
                                    + "|(heading|coming|riding) (to|towards) (you|the customer)",
                            View::onTheWay),
                    status(
                            "on (its|the|their|his|her) way to (the restaurant|pick|collect|get)|en route to the restaurant",
                            view -> view.is("READY") && view.riderAccepted()),
                    status(
                            "picked (it |(the |your )?(food |order )?)?up|collected|left the restaurant"
                                    + "|with (the|your|a) rider|rider (now |already )?has (your|the) (food|order)",
                            View::pickedUp),
                    status(
                            "(is|are|was|been|got|now|already|food|order) (now |already )?ready"
                                    + "|finished (cooking|preparing)|(been|is|was) (already |fully )*prepared",
                            View::ready),
                    status(
                            "being (prepared|cooked|made)|(is|still|are|currently) (still |currently |now )*(preparing|cooking|making)"
                                    + "|in the kitchen|getting (\\w+ )?ready|in preparation",
                            view -> view.is("ACCEPTED")),
                    status(
                            "(restaurant|kitchen) (has |have )?(already )?accepted|order (has |was |is )?(been )?(accepted|confirmed)",
                            view -> view.facts().order().acceptedAt() != null),
                    status("cancelled", view -> view.is("CANCELLED")),
                    status(
                            "delivery (has |was |attempt |is )*(failed|unsuccessful)|failed (to deliver|delivery)"
                                    + "|(could|was) not (be |able to )*deliver(ed)?|unable to deliver",
                            view -> view.is("DELIVERY_FAILED")),
                    status(
                            "(?<!no )rider (has |was |is |have |been |already |now |then )*(accepted|assigned|found)"
                                    + "|(assigned|found) (to )?(a|your|the) rider",
                            View::riderAccepted),
                    status(
                            "no rider (has |have |was |is |been |yet |available )*(accepted|assigned|found|available|taken)"
                                    + "|(looking|search\\w*|waiting) for (a|the|another) (available )?rider",
                            view -> view.is("READY") && !view.riderAccepted()),
                    status(
                            "paid|payment (of [\\w. ]+ )?(has |was |is |been |already )*(received|successful|confirmed"
                                    + "|completed?|worked|went through|gone through|succeeded|accepted|arrived)",
                            View::paid),
                    status(
                            "unpaid|(waiting for|awaiting|pending) (the |your |a )?payment|payment (is|has) (still |yet )*(pending|outstanding|missing|due)",
                            view -> !view.paid()),
                    later(
                            "refund(?!ed)(?! (is|was|will) not)|money back",
                            view -> view.facts().payment().refundDue()),
                    status("refund (is|was|will) not", view -> !view.facts().payment().refundDue()),
                    // We know that one is due, never that the money was sent.
                    later(
                            "refunded|refund (has|was|is) (been )?(\\w+ly )?(processed|issued|sent|initiated|made|on)",
                            _ -> false),
                    later(
                            "(will|should|to) (?!not )(\\w+ )?(arrive|be delivered|reach|be there|be with you)|arriv(es|ing)"
                                    + "|estimated (arrival|time|delivery)|expected (arrival|delivery|at|in|to arrive)",
                            view -> view.facts().arrival().known()),
                    later(
                            "(will|can) (not|no longer) (arrive|be delivered|come)|will never arrive",
                            view -> !view.facts().arrival().known() && !view.delivered()),
                    new Claim(
                            Rule.LATENESS,
                            words("late|delayed|overdue|behind schedule|running behind|delay"),
                            false,
                            View::late),
                    new Claim(
                            Rule.LATENESS,
                            words("on time|on schedule|on track|in time|punctual"),
                            true,
                            view ->
                                    !view.late()
                                            && (view.facts().arrival().known()
                                                    || view.delivered())),
                    // We compare with the promise only to find late orders.
                    new Claim(
                            Rule.LATENESS,
                            words("early|earlier|ahead of (schedule|time)"),
                            true,
                            _ -> false),
                    // "I cannot cancel" speaks of the assistant and is always true.
                    new Claim(
                            Rule.STATUS,
                            words(
                                    "(you|it|order) (can|may) (still |now )*(be )?(cancel|cancelled)"),
                            true,
                            view -> view.facts().order().callerMayCancel()),
                    new Claim(
                            Rule.STATUS,
                            words(
                                    "(you|it|order) (cannot|can no longer)( be)?( cancel| cancelled)"),
                            true,
                            view -> !view.facts().order().callerMayCancel()));

    private static final Pattern KITCHEN_CAUSE =
            Pattern.compile(
                    "\\b(kitchen|restaurant|preparation|cooking|prepar\\w+)\\b.*\\blonger\\b"
                            + "|\\b(because|due to|caused by|since) (of )?(the )?(slow )?(kitchen|restaurant|preparation|cooking)\\b");
    private static final Pattern RIDER_CAUSE =
            Pattern.compile(
                    "\\b(rider|ride|pick ?up|delivery|search)\\b.*\\blonger\\b"
                            + "|\\b(because|due to|caused by|since) (of )?(the |a |no )?(slow )?(rider|ride|pick ?up|search)\\b");

    private AnswerCheck() {}

    private static Claim status(String words, Truth truth) {
        return new Claim(Rule.STATUS, words(words), false, truth);
    }

    private static Claim later(String words, Truth truth) {
        return new Claim(Rule.STATUS, words(words), true, truth);
    }

    private static Pattern words(String alternatives) {
        return Pattern.compile("\\b(" + alternatives + ")\\b");
    }

    /** Models like to emphasise words, and nothing shows that as intended. */
    static String withoutMarkup(String text) {
        return text.replaceAll("[*`#]+", "").replaceAll("\\s+", " ").strip();
    }

    /** Empty when the text may be sent. */
    static Optional<Rule> findProblem(String text, Facts facts) {
        if (text.isBlank()) {
            return Optional.of(Rule.EMPTY);
        }
        if (text.length() > MAX_LENGTH) {
            return Optional.of(Rule.TOO_LONG);
        }
        String plain = normalise(text);
        if (!isEnglish(text, plain)) {
            return Optional.of(Rule.NOT_ENGLISH);
        }
        if (LINK.matcher(plain).find()) {
            return Optional.of(Rule.LINK);
        }
        if (REFERRAL.matcher(plain).find() || PROMISE.matcher(plain).find()) {
            return Optional.of(Rule.PROMISE);
        }
        if (!AnswerNumbers.areKnown(plain, facts)) {
            return Optional.of(Rule.NUMBER);
        }
        for (String sentence : SENTENCE_END.split(plain, -1)) {
            Optional<Rule> problem = findProblemIn(sentence.strip(), facts);
            if (problem.isPresent()) {
                return problem;
            }
        }
        return Optional.empty();
    }

    private static Optional<Rule> findProblemIn(String sentence, Facts facts) {
        View view = new View(facts, namedRecentOrders(sentence, facts));
        for (String part : STATEMENT_END.split(sentence, -1)) {
            if (UNKNOWN_CAUSE.matcher(part).find() && !CAUSE_DENIED.matcher(part).find()) {
                return Optional.of(Rule.CAUSE);
            }
        }
        if (!namesRightStep(sentence, facts)) {
            return Optional.of(Rule.CAUSE);
        }
        if (SOON.matcher(sentence).find()
                && (!facts.arrival().known() || facts.arrival().minutesLeft() > SOON_MINUTES)) {
            return Optional.of(Rule.NUMBER);
        }
        for (String clause : CLAUSE_END.split(sentence, -1)) {
            for (Claim claim : CLAIMS) {
                if (!holds(claim, clause.strip(), view)) {
                    return Optional.of(claim.rule());
                }
            }
        }
        return Optional.empty();
    }

    private static boolean holds(Claim claim, String clause, View view) {
        var matcher = claim.pattern().matcher(clause);
        while (matcher.find()) {
            boolean right =
                    switch (meaningAt(clause.substring(0, matcher.start()))) {
                        case ASSERTED -> claim.truth().of(view);
                        case NEGATED -> !claim.truth().of(view);
                        case NOT_NOW -> !claim.alsoLater() || claim.truth().of(view);
                    };
            if (!right) {
                return false;
            }
        }
        return true;
    }

    private static Meaning meaningAt(String before) {
        // These comfort somebody and deny nothing.
        String text = before.replaceAll("\\b(not worry|no (worries|problem)|not only)\\b", "");
        if (NEGATED_BEFORE.matcher(text).find()) {
            return Meaning.NEGATED;
        }
        return NOT_NOW_BEFORE.matcher(text).find() ? Meaning.NOT_NOW : Meaning.ASSERTED;
    }

    /** A true reason for the wrong step would still be a false answer. */
    private static boolean namesRightStep(String sentence, Facts facts) {
        if (!facts.delay().late()) {
            return true;
        }
        var over = facts.delay().minutesOver();
        DelayReason reason = facts.delay().reason();
        boolean kitchen = over.kitchen() > 0 || reason == DelayReason.KITCHEN_SLOW;
        boolean rider =
                over.findRider() + over.pickup() + over.ride() > 0
                        || reason != DelayReason.KITCHEN_SLOW;
        return (kitchen || !KITCHEN_CAUSE.matcher(sentence).find())
                && (rider || !RIDER_CAUSE.matcher(sentence).find());
    }

    /** A sentence speaks about another order only when it names the time of that order. */
    private static List<RecentOrderFacts> namedRecentOrders(String sentence, Facts facts) {
        if (facts.recentOrders() == null) {
            return List.of();
        }
        return facts.recentOrders().stream()
                .filter(order -> sentence.contains(order.placedAt().toLowerCase(Locale.ROOT)))
                .toList();
    }

    private static boolean isEnglish(String text, String plain) {
        boolean latin =
                text.codePoints()
                        .filter(Character::isLetter)
                        .allMatch(letter ->
                                Character.UnicodeScript.of(letter)
                                        == Character.UnicodeScript.LATIN);
        if (!latin || HINGLISH.matcher(plain).find()) {
            return false;
        }
        String[] words = plain.replaceAll("[^a-z ]", " ").strip().split(" +");
        long english = Arrays.stream(words).filter(ENGLISH_WORDS::contains).count();
        return english >= words.length * ENGLISH_SHARE;
    }

    private static final Map<String, String> SAME_WORDS =
            Map.of(
                    "can't",
                    "cannot",
                    "can not",
                    "cannot",
                    "won't",
                    "will not",
                    "canceled",
                    "cancelled");

    /** Lower case, without short forms, so that each rule has to know only one spelling. */
    private static String normalise(String text) {
        String plain = text.toLowerCase(Locale.ENGLISH).replace('’', '\'').replace('\u00a0', ' ');
        for (Map.Entry<String, String> word : SAME_WORDS.entrySet()) {
            plain = plain.replace(word.getKey(), word.getValue());
        }
        return plain.replace("n't", " not")
                .replaceAll("\\b(it|he|she|that|there|food|order|rider)'s\\b", "$1 is")
                .replace("'ll", " will")
                .replace("'ve", " have")
                .replace("'re", " are")
                .replace("i'm", "i am")
                .replaceAll("[\"“”()]", " ")
                .replaceAll("\\s+", " ");
    }

    /** The facts as one sentence may see them. */
    private record View(Facts facts, List<RecentOrderFacts> others) {

        boolean is(String status) {
            return others.isEmpty()
                    ? facts.order().status().name().equals(status)
                    : others.stream().anyMatch(order -> order.status().name().equals(status));
        }

        boolean delivered() {
            return is("DELIVERED");
        }

        boolean onTheWay() {
            return is("PICKED_UP");
        }

        boolean pickedUp() {
            return is("PICKED_UP") || is("DELIVERED") || is("DELIVERY_FAILED");
        }

        boolean ready() {
            return facts.order().readyAt() != null || is("READY") || pickedUp();
        }

        boolean riderAccepted() {
            return pickedUp() || Boolean.TRUE.equals(facts.arrival().riderAccepted());
        }

        boolean paid() {
            return facts.payment().paid();
        }

        boolean late() {
            return facts.delay().late();
        }
    }
}
