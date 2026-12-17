package ai.mindconnect.ui.stateful;

/**
 * Where {@link TableBinding#load} gets a table's rows: asked for exactly the
 * rows to show, in the order asked for, and for how many there are in all.
 *
 * <pre>{@code
 * (offset, limit, sort) -> new TablePage<>(products.find(query, sort, offset, limit), products.count(query))
 * }</pre>
 */
@FunctionalInterface
public interface TableDataSource<T> {

    /**
     * @param offset how many items to skip, from 0
     * @param limit  how many to return at most
     * @param sort   the order; {@code null} while the user has not sorted
     */
    TablePage<T> load(int offset, int limit, TableSort sort);
}
