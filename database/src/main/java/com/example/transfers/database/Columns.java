package com.example.transfers.database;

import java.util.Collection;
import java.util.Objects;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/** Many rows as one array for each column, so that one statement with {@code unnest} takes all of them. */
public final class Columns {

    private Columns() {}

    public static <T> @Nullable String[] of(Collection<T> rows, Function<T, @Nullable Object> column) {
        @Nullable String[] values = new @Nullable String[rows.size()];
        int row = 0;
        for (T item : rows) {
            values[row++] = Objects.toString(column.apply(item), null);
        }
        return values;
    }
}
