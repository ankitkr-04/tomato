package com.indiaai.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import com.indiaai.tomato.support.TestDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@Import(TestDatabase.class)
class TomatoApplicationTests {

    @Autowired private JdbcClient jdbc;

    @Test
    void startsAndCreatesTheTables() {
        assertThat(jdbc.sql("SELECT count(*) FROM accounts").query(Integer.class).single())
                .isZero();
    }
}
