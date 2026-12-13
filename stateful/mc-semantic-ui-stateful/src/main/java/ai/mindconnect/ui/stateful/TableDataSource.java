package ai.mindconnect.ui.stateful;

import java.util.List;

/**
 * Where a {@link TableBinding} gets its rows: asked once per render for
 * exactly the rows on screen, in the order asked for, and for how many there
 * are in all.
 *
 * <pre>{@code
 * (offset, limit, sort) -> new TableDataSource.Page<>(products.find(query, sort, offset, limit), products.count(query))
 * }</pre>
 */
@FunctionalInterface
public interface TableDataSource<T> {

    /**
     * @param offset how many items to skip, from 0
     * @param limit  how many to return at most
     * @param sort   the order; {@code null} while the user has not sorted
     */
    Page<T> load(int offset, int limit, TableSort sort);

    /** The items asked for, and how many the whole table has. */
    record Page<T>(List<T> items, long total) {

        public Page {
            items = List.copyOf(items);
        }
    }
}
