package com.indiaai.tomato.support;

import org.springframework.jdbc.core.simple.JdbcClient;

/** Makes every insert into one table fail inside PostgreSQL until it is closed. */
public final class BrokenTable implements AutoCloseable {

    private final JdbcClient jdbc;
    private final String table;

    public BrokenTable(JdbcClient jdbc, String table) {
        this.jdbc = jdbc;
        this.table = table;
        jdbc.sql(
                        """
                        CREATE OR REPLACE FUNCTION refuse_insert() RETURNS trigger LANGUAGE plpgsql
                        AS $$ BEGIN RAISE EXCEPTION 'planted failure'; END $$
                        """)
                .update();
        jdbc.sql(
                        "CREATE TRIGGER refuse BEFORE INSERT ON "
                                + table
                                + " FOR EACH ROW EXECUTE FUNCTION refuse_insert()")
                .update();
    }

    @Override
    public void close() {
        jdbc.sql("DROP TRIGGER refuse ON " + table).update();
    }
}
