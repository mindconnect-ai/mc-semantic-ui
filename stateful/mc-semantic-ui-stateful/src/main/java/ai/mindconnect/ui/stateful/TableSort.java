package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiTable;

import java.util.Objects;

/**
 * The order a {@link TableDataSource} is asked for: the name of a sortable
 * {@link TableColumn} and a direction. A source gets {@code null} while the
 * user has not sorted, and uses its own order then.
 */
public record TableSort(String column, UiTable.SortDirection direction) {

    public TableSort {
        Objects.requireNonNull(column, "column");
        Objects.requireNonNull(direction, "direction");
    }

    /** Whether this sorts by {@code column}. */
    public boolean by(TableColumn<?, ?> column) {
        return this.column.equals(column.name());
    }

    public boolean descending() {
        return direction == UiTable.SortDirection.DESC;
    }
}
