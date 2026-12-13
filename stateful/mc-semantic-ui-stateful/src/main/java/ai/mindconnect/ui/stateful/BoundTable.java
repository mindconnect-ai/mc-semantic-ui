package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiTable;

import java.util.Objects;

/**
 * A {@link TableBinding} rendered for one state: the {@link UiTable} to add
 * actions to and customise, the node to place on the page — the table
 * itself, or with "load more" the table and the button below it —, and, for
 * a table with editable columns, what saves an edited row.
 */
public final class BoundTable {

    /** Saves the valid values of an edited row. */
    @FunctionalInterface
    public interface RowSaveHandler {
        /**
         * @param rowId  the row that was edited
         * @param values its editable columns' values, read with their fields: {@code values.get(PRICE)}
         */
        void save(String rowId, FormValues values) throws Exception;
    }

    private final UiTable table;
    private final long total;
    private UiNode node;
    private RowSaveHandler rowSaveHandler;

    BoundTable(UiTable table, UiNode node, long total) {
        this.table = table;
        this.node = node;
        this.total = total;
    }

    /** The table, with columns, the rows on screen, pagination and sort markers; add actions and row actions here. */
    public UiTable table() {
        return table;
    }

    /** What to place on the page. */
    public UiNode node() {
        return node;
    }

    /** How many items the source has in all, as it said in this render. */
    public long total() {
        return total;
    }

    /**
     * What a valid Save of an edited row calls; the row then leaves edit mode,
     * unless the handler put a message into the table's
     * {@link TableState#rowForm()} — a name already taken, say. Set it in
     * the same render, for every table with editable columns.
     */
    public BoundTable onRowSave(RowSaveHandler handler) {
        this.rowSaveHandler = Objects.requireNonNull(handler, "handler");
        return this;
    }

    BoundTable placedAs(UiNode node) {
        this.node = node;
        return this;
    }

    RowSaveHandler rowSaveHandler() {
        if (rowSaveHandler == null) {
            throw new IllegalStateException("table \"" + table.getId() + "\" has editable columns but no onRowSave(...)");
        }
        return rowSaveHandler;
    }
}
