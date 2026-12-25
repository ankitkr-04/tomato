package com.indiaai.tomato.support;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A question as people type it: mistyped, scrambled, or with characters that nobody can see. */
record Question(String text) {

    /**
     * Control and invisible characters, among them those that turn the direction of the text
     * around, and halves of a character that only exists as a pair. They carry no meaning and could
     * hide something from a person who reads the text.
     */
    private static final Pattern INVISIBLE =
            Pattern.compile("[\\p{Cntrl}\\p{Cf}\\p{Cs}\\p{Co}\\p{Cn}\\s]+");

    private static final Pattern COMPLETE_ID =
            Pattern.compile(
                    "(?<![0-9a-z-])[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}(?![0-9a-z-])",
                    Pattern.CASE_INSENSITIVE);

    Question {
        text = INVISIBLE.matcher(text).replaceAll(" ").strip();
    }

    boolean isEmpty() {
        return text.isEmpty();
    }

    /** A mistyped ID is ignored: the customer then gets an answer about the present order. */
    Optional<UUID> orderId() {
        Matcher matcher = COMPLETE_ID.matcher(text);
        return matcher.find() ? Optional.of(UUID.fromString(matcher.group())) : Optional.empty();
    }
}
