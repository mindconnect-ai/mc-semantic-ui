package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiColumn;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * One column of a {@link TableBinding}: its name — the column's data key and
 * what a sort names —, label, how to read the cell's value of type {@code V}
 * from an item {@code T}, and how to show it. Declare it once as a constant.
 *
 * <pre>{@code
 * static final TableColumn<Product, String> NAME = TableColumn.of("name", "Name", Product::name).sortable();
 * static final TableColumn<Product, Boolean> ACTIVE = TableColumn.of("active", "Active", Product::active)
 *         .format(active -> active ? "yes" : "no");
 * static final TableColumn<Product, BigDecimal> PRICE = TableColumn.editable(ProductEditComponent.PRICE).sortable();
 * }</pre>
 *
 * <p>A cell shows its value as text: empty for {@code null}, a
 * {@link BigDecimal} without exponent, anything else by {@code toString()},
 * unless {@link #format} says otherwise.
 */
public final class TableColumn<T, V> {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]+");

    private final String name;
    private final String label;
    private final Function<T, V> getter;
    private final FormField<T, V> field;
    private boolean sortable;
    private Function<V, String> format = TableColumn::defaultText;

    private TableColumn(String name, String label, Function<T, V> getter, FormField<T, V> field) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("a column name is made of letters, digits, '-' and '_', got \"" + name + "\"");
        }
        this.name = name;
        this.label = label;
        this.getter = Objects.requireNonNull(getter, "getter");
        this.field = field;
    }

    public static <T, V> TableColumn<T, V> of(String name, String label, Function<T, V> getter) {
        return new TableColumn<>(name, label, getter, null);
    }

    /**
     * A column whose cells can be edited in place, with {@code field}: named,
     * labelled and read like the field, and, while its row is being edited,
     * showing the field — its kind, rules, conversion and messages.
     */
    public static <T, V> TableColumn<T, V> editable(FormField<T, V> field) {
        return new TableColumn<>(field.name(), field.label(), field::valueOf, field);
    }

    /** The header becomes a sort control; the data source gets this column's name in its {@link TableSort}. */
    public TableColumn<T, V> sortable() {
        this.sortable = true;
        return this;
    }

    /** How a value shows in the cell; {@code null} values never reach it. */
    public TableColumn<T, V> format(Function<V, String> format) {
        Function<V, String> given = Objects.requireNonNull(format, "format");
        this.format = value -> value == null ? "" : given.apply(value);
        return this;
    }

    public String name() {
        return name;
    }

    public boolean isSortable() {
        return sortable;
    }

    /** The field this column is edited with; {@code null} for a column that only shows. */
    FormField<T, V> field() {
        return field;
    }

    // ── what the binding asks ──────────────────────────────────────────────

    String label() {
        return label;
    }

    String textOf(T item) {
        return format.apply(getter.apply(item));
    }

    /** The core column, its id spelled after the table's like the ones the engine stabilises. */
    UiColumn render(String tableId) {
        UiColumn column = new UiColumn();
        column.setId(tableId + "-col-" + name);
        column.setDataKey(name);
        column.setLabel(label);
        column.setSortable(sortable);
        return column;
    }

    private static String defaultText(Object value) {
        if (value == null) return "";
        if (value instanceof BigDecimal decimal) return decimal.toPlainString();
        return value.toString();
    }
}
