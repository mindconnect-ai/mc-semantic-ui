package ai.mindconnect.ui.stateful;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Reaching one field of a form state by its declared field rather than its name. */
class FormStateTypedTest {

    record Order(String email, BigDecimal total, LocalDate due, Boolean paid) { }

    static final FormField<Order, String> EMAIL = FormField.text("email", "Email", Order::email).required();
    static final FormField<Order, BigDecimal> TOTAL = FormField.decimal("total", "Total", Order::total);
    static final FormField<Order, LocalDate> DUE = FormField.date("due", "Due", Order::due);
    static final FormField<Order, Boolean> PAID = FormField.bool("paid", "Paid", Order::paid);
    static final FormBinding<Order> ORDER_FORM = FormBinding.of(EMAIL, TOTAL, DUE, PAID);

    @Test
    void inputPreFillsOneFieldSpelledAsTheFieldSpellsIt() {
        var state = ORDER_FORM.stateOf(null)
                .input(TOTAL, new BigDecimal("12.50")).input(DUE, LocalDate.of(2026, 1, 31)).input(PAID, true).input(EMAIL, null);

        assertThat(state.input("total")).isEqualTo("12.50");
        assertThat(state.input("due")).isEqualTo("2026-01-31");
        assertThat(state.input("paid")).isEqualTo("true");
        assertThat(state.input("email")).isEqualTo("");
        assertThat(ORDER_FORM.fields(state, id -> id).get(2).getValue()).isEqualTo("2026-01-31");
    }

    @Test
    void fieldErrorByField() {
        var state = new FormState();
        var values = ORDER_FORM.submit(new UiEvent("save", "click", null,
                Map.of("email", "a@b.c", "total", "1", "due", "", "paid", false), List.of(), null), state);
        assertThat(values).isPresent();

        state.fieldError(EMAIL, "Already taken.");
        assertThat(state.fieldError(EMAIL)).isEqualTo("Already taken.");
        assertThat(state.fieldError("email")).isEqualTo("Already taken.");
        assertThat(state.hasErrors()).isTrue();
    }
}
