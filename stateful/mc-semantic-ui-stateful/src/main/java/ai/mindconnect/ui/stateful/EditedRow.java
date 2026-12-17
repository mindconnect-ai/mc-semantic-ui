package ai.mindconnect.ui.stateful;

/**
 * The row of a table whose Save passed the fields' checks: its id, and where
 * to put a message that keeps it in edit mode — a name already taken, say.
 */
public final class EditedRow implements FormErrors {

    private final String id;
    private final FormState state;

    EditedRow(String id, FormState state) {
        this.id = id;
        this.state = state;
    }

    /** The id of the row, as the table's binding derives it from the item. */
    public String id() {
        return id;
    }

    @Override
    public void fieldError(String fieldName, String message) {
        state.fieldError(fieldName, message);
    }

    @Override
    public void formError(String message) {
        state.formError(message);
    }
}
