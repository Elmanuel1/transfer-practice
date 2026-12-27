package com.example.transfers.database;

import java.sql.SQLException;
import java.util.regex.Pattern;
import org.springframework.core.NestedExceptionUtils;

/** PostgreSQL answers, but does not let this app in. A person must fix that, and a repeat cannot help. */
public final class RefusedLogin {

    // The user, its password, its permissions or the database is wrong. The last one comes from the driver, such as when there
    // is no password.
    private static final Pattern STATES = Pattern.compile("28...|42501|3D000|08004");

    private RefusedLogin() {}

    public static boolean caused(Throwable failed) {
        return NestedExceptionUtils.getMostSpecificCause(failed) instanceof SQLException cause
                && STATES.matcher(String.valueOf(cause.getSQLState())).matches();
    }
}
