package com.indiaai.tomato.common;

import java.sql.SQLException;
import org.springframework.dao.DataAccessException;

/** PostgreSQL error codes that Spring does not turn into exceptions of their own. */
public final class SqlState {

    private static final String DATA_EXCEPTION_CLASS = "22";
    private static final String LOCK_NOT_AVAILABLE = "55P03";
    private static final String DEADLOCK_DETECTED = "40P01";

    private SqlState() {}

    /** A value that the column type cannot hold. */
    public static boolean isInvalidData(DataAccessException exception) {
        return of(exception).startsWith(DATA_EXCEPTION_CLASS);
    }

    /** Another transaction was in the way. The same request can succeed a moment later. */
    static boolean isLockFailure(DataAccessException exception) {
        String state = of(exception);
        return state.equals(LOCK_NOT_AVAILABLE) || state.equals(DEADLOCK_DETECTED);
    }

    private static String of(DataAccessException exception) {
        return exception.getMostSpecificCause() instanceof SQLException cause
                        && cause.getSQLState() != null
                ? cause.getSQLState()
                : "";
    }
}
