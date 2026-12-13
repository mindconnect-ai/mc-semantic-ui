package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiRow;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiTable;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * A table declared once: its {@link TableColumn}s, how to read a row's id
 * from an item of type {@code T}, the page size, and whether it pages or
 * loads more. From it come the rendered {@link UiTable} — columns, the rows
 * on screen, pagination, sort markers — with its page and sort listeners
 * bound ({@code table(...)} in a view or component), and the
 * {@link TableState} that keeps page and sort from one event to the next.
 *
 * <pre>{@code
 * static final TableColumn<Product, String> NAME = TableColumn.of("name", "Name", Product::name).sortable();
 * static final TableColumn<Product, BigDecimal> PRICE = TableColumn.of("price", "Price", Product::price).sortable();
 * static final TableBinding<Product> PRODUCT_TABLE = TableBinding.of(p -> p.id().toString(), NAME, PRICE).pageSize(10);
 *
 * // state:  TableState table = new TableState();
 * // render: BoundTable products = table("products", PRODUCT_TABLE, s.table,
 * //             (offset, limit, sort) -> new TableDataSource.Page<>(repo.find(sort, offset, limit), repo.count()));
 * //         products.table().rowAction(onRow(UiAction.danger("delete", "Delete")).click(e -> repo.delete(e.rowId())));
 * //         page.child(products.node());
 * }</pre>
 *
 * <p>The source is asked for one page per render: with pages the page shown,
 * with {@link #loadMore()} everything loaded so far. Rows never go into the
 * state. Declare the binding once and share it as a constant.
 */
public final class TableBinding<T> {

    private final Function<T, String> rowId;
    private final List<TableColumn<T, ?>> columns;
    private int pageSize = 20;
    private boolean loadMore;

    private TableBinding(Function<T, String> rowId, List<TableColumn<T, ?>> columns) {
        this.rowId = rowId;
        this.columns = columns;
    }

    /** @param rowId a row's id — stable, unique in the table, derived from the data */
    @SafeVarargs
    public static <T> TableBinding<T> of(Function<T, String> rowId, TableColumn<T, ?>... columns) {
        Objects.requireNonNull(rowId, "rowId");
        var names = new HashSet<String>();
        for (TableColumn<T, ?> column : columns) {
            if (!names.add(column.name())) {
                throw new IllegalArgumentException("two columns named \"" + column.name() + "\" in one table");
            }
        }
        return new TableBinding<>(rowId, List.of(columns));
    }

    /** Rows per page, or per "load more"; 20 by default. */
    public TableBinding<T> pageSize(int pageSize) {
        if (pageSize < 1) throw new IllegalArgumentException("a page has at least one row");
        this.pageSize = pageSize;
        return this;
    }

    /**
     * Instead of pages, a "Load more" button below the table that adds the
     * next page's rows to the ones shown; the patch appends them.
     */
    public TableBinding<T> loadMore() {
        this.loadMore = true;
        return this;
    }

    /** The table as {@code state} has it, its listeners bound in {@code part}; ids go through {@code part.id(...)}. */
    BoundTable render(SuiStatefulPart<?> part, String localId, TableState state, TableDataSource<T> source) {
        String tableId = part.id(localId);
        TableSort sort = sortableColumn(state.sort());
        int page = state.page();

        TableDataSource.Page<T> rows;
        if (loadMore) {
            rows = source.load(0, page * pageSize, sort);
        } else {
            rows = source.load((page - 1) * pageSize, pageSize, sort);
            int lastPage = (int) Math.max(1, (rows.total() + pageSize - 1) / pageSize);
            if (page > lastPage) {
                // Fewer items than when the user paged here: show the last page there is.
                page = lastPage;
                rows = source.load((page - 1) * pageSize, pageSize, sort);
            }
        }

        UiTable table = UiTable.of(tableId, null);
        columns.forEach(column -> table.column(column.render(tableId)));
        for (T item : rows.items()) table.row(row(item));

        if (columns.stream().anyMatch(TableColumn::isSortable)) {
            if (sort != null) table.sortedBy(sort.column(), sort.direction());
            part.on(table).sort(e -> state.sortedBy(sortableColumn(e.sortColumn()), e.sortDirection()));
        }

        if (loadMore) {
            // Always the same block, so the button leaves by a REMOVE once everything is loaded.
            UiStack block = UiStack.of(tableId + "-block").child(table);
            if (rows.items().size() < rows.total()) {
                block.child(part.on(UiAction.secondary(tableId + "-more", "Load more"))
                        .click(e -> state.page(state.page() + 1)));
            }
            return new BoundTable(table, block, rows.total());
        }
        if (rows.total() > pageSize) {
            table.paginate(page, pageSize, rows.total());
            part.on(table).page(e -> state.page(e.intValue("page", 1)));
        }
        return new BoundTable(table, table, rows.total());
    }

    private UiRow row(T item) {
        UiRow row = new UiRow();
        row.setId(rowId.apply(item));
        for (TableColumn<T, ?> column : columns) row.put(column.name(), column.textOf(item));
        return row;
    }

    /** {@code sort} when it names a sortable column of this table, otherwise {@code null}. */
    private TableSort sortableColumn(TableSort sort) {
        return sort != null && sortableColumn(sort.column()) != null ? sort : null;
    }

    private String sortableColumn(String name) {
        return columns.stream().filter(c -> c.isSortable() && c.name().equals(name)).findFirst()
                .map(TableColumn::name).orElse(null);
    }
}
