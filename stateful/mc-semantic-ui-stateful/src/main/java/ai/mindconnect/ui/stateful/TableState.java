package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiTable;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * What a bound table keeps between events: the page — with pages the one
 * shown, with "load more" how many pages are loaded — and the sort. Never
 * the rows: the {@link TableDataSource} is asked for them in every render.
 *
 * <p>Put one in the state of the view or component that shows the table,
 * {@code new TableState()} to start on the first page, unsorted. Plain JSON,
 * defaults left out: {@code {"page":2,"sortColumn":"price","sortDirection":"DESC"}}.
 */
@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY,
        getterVisibility = JsonAutoDetect.Visibility.NONE, isGetterVisibility = JsonAutoDetect.Visibility.NONE)
@JsonInclude(JsonInclude.Include.NON_DEFAULT)
public final class TableState {

    private int page = 1;
    private String sortColumn;
    private UiTable.SortDirection sortDirection;

    /** With pages the page shown, with "load more" the number of pages loaded; from 1. */
    public int page() {
        return page;
    }

    /** Goes to {@code page} — {@code 1} after the caller changed what the table shows, a search say. */
    public TableState page(int page) {
        this.page = Math.max(1, page);
        return this;
    }

    /** The sort the source is asked for; {@code null} while unsorted. */
    public TableSort sort() {
        return sortColumn == null ? null : new TableSort(sortColumn, sortDirection == null ? UiTable.SortDirection.ASC : sortDirection);
    }

    /** Sorts by {@code column} and goes back to the first page. */
    public TableState sortedBy(String column, UiTable.SortDirection direction) {
        this.sortColumn = column;
        this.sortDirection = column == null ? null : direction;
        this.page = 1;
        return this;
    }
}
