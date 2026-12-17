package ai.mindconnect.ui.stateful;

/** Saves the valid values of a table row edited in place. */
@FunctionalInterface
public interface RowSaveHandler {

    /**
     * @param row    the row that was edited; a message put on it keeps the row in edit mode
     * @param values its editable columns' values, read with their fields: {@code values.get(PRICE)}
     */
    void save(EditedRow row, FormValues values) throws Exception;
}
