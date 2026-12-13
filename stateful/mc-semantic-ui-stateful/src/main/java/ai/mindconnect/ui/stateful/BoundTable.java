package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiTable;

/**
 * A {@link TableBinding} rendered for one state: the {@link UiTable} to add
 * actions to and customise, and the node to place on the page — the table
 * itself, or with "load more" the table and the button below it.
 */
public final class BoundTable {

    private final UiTable table;
    private final UiNode node;
    private final long total;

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
}
