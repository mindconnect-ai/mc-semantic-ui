package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiColumn;
import ai.mindconnect.ui.model.UiField;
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
 * loads more. {@link #load} asks a source for the rows the model's
 * {@link TableState} — page and sort — calls for; {@code table(...)} in a
 * view or component renders them, with the sort and paging listeners bound.
 *
 * <pre>{@code
 * static final TableBinding<Product> PRODUCTS = TableBinding.of(p -> p.id().toString(),
 *         TableColumn.of("name", "Name", Product::name).sortable(),
 *         TableColumn.of("price", "Price", Product::price).sortable()).pageSize(10);
 *
 * // model:   TableState table = new TableState(); TablePage<Product> products;
 * // loading: model.products = PRODUCTS.load(model.table, (offset, limit, sort) ->
 * //              new TablePage<>(repository.find(sort, offset, limit), repository.count()));
 * // render:  table(PRODUCTS, model.table, model.products, () -> reload(model))
 * }</pre>
 *
 * <p>The rows live in the model like everything else the page shows; the
 * sort, page and "load more" listeners update the {@link TableState} and
 * call the reload the page passes. Declare the binding once and share it as
 * a constant.
 *
 * <p><b>Editing in a row.</b> Columns made with {@link TableColumn#editable}
 * add an "Edit" button to every row. It turns that row's editable cells into
 * the columns' {@link FormField}s, with "Save" and "Cancel" in place of the
 * button; one row at a time, and starting another drops what was typed in the
 * first. Save converts and checks the input like a {@link FormBinding}: errors
 * stay in the cells with the input, valid values go to the page's
 * {@link RowSaveHandler}, and the row leaves edit mode unless the handler put
 * a message on the {@link EditedRow}. Needs the SPA: a row's cells cannot be
 * one {@code <form>} in HTML.
 */
public final class TableBinding<T> {

    /** The data key of the column that holds Edit, or Save and Cancel; not a possible column name. */
    static final String EDIT_COLUMN = ".edit";

    private final Function<T, String> rowId;
    private final List<TableColumn<T, ?>> columns;
    /** The editable columns' fields as one form; {@code null} when no column is editable. */
    private FormBinding<T> rowForm;
    private int pageSize = 20;
    private boolean loadMore;

    private TableBinding(Function<T, String> rowId, List<TableColumn<T, ?>> columns, FormBinding<T> rowForm) {
        this.rowId = rowId;
        this.columns = columns;
        this.rowForm = rowForm;
    }

    /** @param rowId a row's id — stable, unique in the table, derived from the data */
    @SafeVarargs
    @SuppressWarnings("unchecked")
    public static <T> TableBinding<T> of(Function<T, String> rowId, TableColumn<T, ?>... columns) {
        Objects.requireNonNull(rowId, "rowId");
        var names = new HashSet<String>();
        for (TableColumn<T, ?> column : columns) {
            if (!names.add(column.name())) {
                throw new IllegalArgumentException("two columns named \"" + column.name() + "\" in one table");
            }
        }
        FormField<T, ?>[] fields = List.of(columns).stream().map(TableColumn::field).filter(Objects::nonNull)
                .toArray(FormField[]::new);
        return new TableBinding<>(rowId, List.of(columns), fields.length == 0 ? null : FormBinding.of(fields));
    }

    /**
     * Edits rows with the rules of {@code form} — the form the same fields are
     * declared in: its rules across fields and its validator (Bean Validation,
     * say) apply to a row as to the form. Every editable column's field must be
     * a field of {@code form}, checked now. A row has only its editable
     * columns, so a rule whose message goes on another field, or that reads
     * another field, does not apply to a row; a rule above the whole form
     * shows as the message of the row's first editable cell.
     */
    public TableBinding<T> editWith(FormBinding<T> form) {
        if (rowForm == null) throw new IllegalStateException("editWith needs a table with editable columns");
        rowForm = form.part(rowForm.fields());
        return this;
    }

    /**
     * Checks an edited row beyond its fields' own rules, as
     * {@link FormBinding#validateWith} does a form; needs editable columns.
     */
    public TableBinding<T> validateWith(FormValidator<T> validator) {
        if (rowForm == null) throw new IllegalStateException("validateWith needs a table with editable columns");
        rowForm.validateWith(validator);
        return this;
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

    /**
     * The rows {@code state} calls for, from {@code source}: with pages the
     * page shown — the last there is, when fewer items are left than when the
     * user paged there —, with "load more" everything loaded so far.
     */
    public TablePage<T> load(TableState state, TableDataSource<T> source) {
        TableSort sort = sortableColumn(state.sort());
        int page = state.page();
        if (loadMore) return source.load(0, page * pageSize, sort);
        TablePage<T> rows = source.load((page - 1) * pageSize, pageSize, sort);
        int lastPage = (int) Math.max(1, (rows.total() + pageSize - 1) / pageSize);
        if (page > lastPage) {
            state.page(lastPage);
            rows = source.load((lastPage - 1) * pageSize, pageSize, sort);
        }
        return rows;
    }

    /** The table showing {@code rows} as {@code state} has it, its listeners bound in {@code part}. */
    UiTable render(SuiStatefulPart<?> part, Mount mount, String localId, TableState state, TablePage<T> rows,
                   Runnable reload, RowSaveHandler rowSave) {
        if (rowForm != null && rowSave == null) {
            throw new IllegalStateException("table \"" + localId + "\" has editable columns: pass a RowSaveHandler to table(...)");
        }
        String tableId = mount.id(localId);
        TableSort sort = sortableColumn(state.sort());
        int page = Math.min(state.page(), (int) Math.max(1, (rows.total() + pageSize - 1) / pageSize));

        UiTable table = UiTable.of(tableId, null);
        mount.namespaced(table);
        columns.forEach(column -> table.column(column.render(tableId)));
        if (rowForm != null) table.column(editColumn(part, mount, tableId, state, rows.items()));
        for (T item : rows.items()) {
            UiRow row = row(item);
            if (rowForm != null && row.getId().equals(state.editingRowId())) {
                editing(part, mount, localId, tableId, state, row, reload, rowSave);
            }
            table.row(row);
        }

        if (columns.stream().anyMatch(TableColumn::isSortable)) {
            if (sort != null) table.sortedBy(sort.column(), sort.direction());
            part.on(table).sort(e -> {
                state.sortedBy(sortableColumn(e.sortColumn()), e.sortDirection()).stopEditing();
                reload.run();
            });
        }

        if (loadMore) {
            // Always the same block, so the button leaves by a REMOVE once everything is loaded.
            UiStack block = UiStack.of(tableId + "-block");
            mount.namespaced(block);
            block.child(table);
            if (rows.items().size() < rows.total()) {
                UiAction more = UiAction.secondary(tableId + "-more", "Load more");
                mount.namespaced(more);
                block.child(part.on(more).click(e -> {
                    state.page(state.page() + 1);
                    reload.run();
                }));
            }
            part.page().replaceAfterRender(table, block);
            return table;
        }
        if (rows.total() > pageSize) {
            table.paginate(page, pageSize, rows.total());
            part.on(table).page(e -> {
                state.page(e.intValue("page", 1)).stopEditing();
                reload.run();
            });
        }
        return table;
    }

    private UiRow row(T item) {
        UiRow row = new UiRow();
        row.setId(rowId.apply(item));
        for (TableColumn<T, ?> column : columns) row.put(column.name(), column.textOf(item));
        return row;
    }

    /**
     * The column with every row's Edit button: one template for all rows, its
     * trigger keeping the core's {@code {id}}, so one listener serves them all.
     */
    private UiColumn editColumn(SuiStatefulPart<?> part, Mount mount, String tableId, TableState state, List<T> items) {
        UiAction template = UiAction.secondary(tableId + "-edit", "Edit");
        mount.namespaced(template);
        UiAction edit = part.onRow(template).click(e -> items.stream()
                .filter(item -> rowId.apply(item).equals(e.rowId())).findFirst()
                .ifPresent(item -> state.startEditing(e.rowId(), rowForm.stateOf(item))));
        UiColumn column = new UiColumn();
        column.setId(tableId + "-edit-column");
        column.setDataKey(EDIT_COLUMN);
        column.setLabel("");
        column.setCellTemplate(edit);
        return column;
    }

    /** The row being edited: the fields in the editable cells, Save and Cancel in place of Edit. */
    private void editing(SuiStatefulPart<?> part, Mount mount, String localId, String tableId, TableState state,
                         UiRow row, Runnable reload, RowSaveHandler rowSave) {
        // A row has no place above its fields: a message on the whole row goes on its first editable cell.
        String rowMessage = state.rowForm().formError();
        for (TableColumn<T, ?> column : columns) {
            if (column.field() == null) continue;
            FormField<T, ?> field = column.field();
            String message = state.rowForm().fieldError(field.name());
            if (rowMessage != null) {
                message = message == null ? rowMessage : rowMessage + " " + message;
                rowMessage = null;
            }
            UiField cell = rowForm.renderField(field, mount.id(localId + SuiStatefulPart.ID_SEPARATOR + field.name()),
                    state.rowForm().input(field.name()), message);
            mount.namespaced(cell);
            row.cell(column.name(), cell);
        }
        UiAction saveButton = UiAction.primary(tableId + "-save", "Save");
        UiAction cancelButton = UiAction.secondary(tableId + "-cancel", "Cancel");
        UiStack buttons = UiStack.of(tableId + "-editing").direction(UiStack.Direction.HORIZONTAL);
        mount.namespaced(saveButton);
        mount.namespaced(cancelButton);
        mount.namespaced(buttons);
        UiAction save = part.on(saveButton).payloadOf(tableId).click(e -> {
            var values = rowForm.submitInto(e.within(localId), state.rowForm());
            if (values.isEmpty()) return;
            String editedRowId = state.editingRowId();
            rowSave.save(new EditedRow(editedRowId, state.rowForm()), values.get());
            if (!state.rowForm().hasErrors()) {
                state.stopEditing();
                reload.run();
            }
        });
        UiAction cancel = part.on(cancelButton).click(e -> state.stopEditing());
        row.cell(EDIT_COLUMN, buttons.child(save).child(cancel));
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
