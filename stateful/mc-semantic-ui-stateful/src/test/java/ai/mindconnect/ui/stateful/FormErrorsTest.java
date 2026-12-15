package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiField;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A form shows its object's values spelled as each field spells them; messages are put on a field by the field. */
class FormErrorsTest {

    record Order(String email, BigDecimal total, LocalDate due, Boolean paid) { }

    static final FormField<Order, String> EMAIL = FormField.text("email", "Email", Order::email).required();
    static final FormField<Order, BigDecimal> TOTAL = FormField.decimal("total", "Total", Order::total);
    static final FormField<Order, LocalDate> DUE = FormField.date("due", "Due", Order::due);
    static final FormField<Order, Boolean> PAID = FormField.bool("paid", "Paid", Order::paid);
    static final FormBinding<Order> ORDER_FORM = FormBinding.of(EMAIL, TOTAL, DUE, PAID);

    @Test
    void theFieldsShowTheObjectSpelledAsTheFieldsSpellIt() {
        List<UiField> fields = new ArrayList<>();
        ORDER_FORM.render(null, new Order(null, new BigDecimal("12.50"), LocalDate.of(2026, 1, 31), true), id -> id,
                (field, ui) -> fields.add(ui));
        assertThat(fields).extracting(UiField::getValue).containsExactly("", "12.50", "2026-01-31", true);
    }

    @Test
    void aMessageGoesOnAFieldByTheField() {
        var state = new FormState();
        var values = ORDER_FORM.submitInto(new UiEvent("save", "click", null,
                Map.of("email", "a@b.c", "total", "1", "due", "", "paid", false), List.of(), null), state);
        assertThat(values).isPresent();

        FormErrors errors = state;
        errors.fieldError(EMAIL, "Already taken.");
        assertThat(state.fieldError("email")).isEqualTo("Already taken.");
        assertThat(state.hasErrors()).isTrue();

        var row = new EditedRow("r1", new FormState());
        row.fieldError(TOTAL, "Too much.");
        row.formError("Changed meanwhile.");
        assertThat(row.id()).isEqualTo("r1");
    }
}
