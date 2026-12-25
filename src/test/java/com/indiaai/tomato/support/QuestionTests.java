package com.indiaai.tomato.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("fast")
class QuestionTests {

    private static final String ID = "019b5a3c-1111-7222-8333-444455556666";

    @Test
    void removesWhatNobodyCanSee() {
        assertThat(new Question(" where\u0000is\r\n\tmy\u200B order\u202E?\uD800 ").text())
                .isEqualTo("where is my order ?");
        assertThat(new Question("\u200B\u0000\uDC00 \u2066").isEmpty()).isTrue();
    }

    @Test
    void keepsWhatPeopleReallyType() {
        String text = "मेरा order कहाँ है?? 😡 ?ƃuol os ʎɥʍ";

        assertThat(new Question(text).text()).isEqualTo(text);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "where is " + ID,
                "order:" + ID + "?",
                "where is 019B5A3C-1111-7222-8333-444455556666 now",
                "(" + ID + ")"
            })
    void findsACompleteId(String text) {
        assertThat(new Question(text).orderId()).contains(UUID.fromString(ID));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "where is my order",
                "019b5a3c-1111-7222-8333-44445555666",
                "019b5a3c-1111-7222-8333-4444555566667",
                "019b5a3c-1111-7222-8333-44445555666x",
                "019b5a3c 1111 7222 8333 444455556666",
                "019b5a3c-1111-7222-8333"
            })
    void ignoresAMistypedId(String text) {
        assertThat(new Question(text).orderId()).isEmpty();
    }
}
