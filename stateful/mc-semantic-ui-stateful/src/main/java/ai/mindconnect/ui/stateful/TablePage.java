package ai.mindconnect.ui.stateful;

import java.util.List;

/**
 * Rows of a table as the model holds them: the items on screen — with "load
 * more" all loaded so far — and how many the whole table has. Made by
 * {@link TableBinding#load}; stored with the model like any other field, or
 * filled in {@code beforeRender} when the field is {@code transient}.
 */
public record TablePage<T>(List<T> items, long total) {

    public TablePage {
        items = List.copyOf(items);
    }

    /** No rows. */
    public static <T> TablePage<T> empty() {
        return new TablePage<>(List.of(), 0);
    }
}
