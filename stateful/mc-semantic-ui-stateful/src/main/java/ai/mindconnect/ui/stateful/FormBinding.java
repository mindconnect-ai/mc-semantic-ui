package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiField;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * A form declared once: its {@link FormField}s, read from an object of type
 * {@code T}, and rules across fields. From it come the rendered fields with
 * the user's last input and their messages ({@code form(...)} in a view or
 * component), the converted and checked values of a submit, and the
 * {@link FormState} that carries input and messages from one event to the
 * next.
 *
 * <pre>{@code
 * static final FormField<Product, String> NAME = FormField.text("name", "Name", Product::name).required();
 * static final FormField<Product, BigDecimal> PRICE = FormField.decimal("price", "Price", Product::price).min(BigDecimal.ZERO);
 * static final FormBinding<Product> PRODUCT_FORM = FormBinding.of(NAME, PRICE);
 *
 * // opening:  s.form = PRODUCT_FORM.stateOf(product);
 * // render:   form("form", PRODUCT_FORM, s.form).action(on(save).click(e ->
 * //               PRODUCT_FORM.submit(e, s.form).ifPresent(v -> products.save(product.with(v.get(NAME), v.get(PRICE))))));
 * }</pre>
 *
 * <p>The binding never writes into the object: the valid values come back as
 * {@link FormValues}, from which the caller builds a record or calls a bean's
 * setters. Declare it once and share it as a constant.
 */
public final class FormBinding<T> {

    private record CrossFieldRule(String fieldName, Predicate<FormValues> test, String message) { }

    private final List<FormField<T, ?>> fields;
    private final List<CrossFieldRule> crossFieldRules = new ArrayList<>();

    private FormBinding(List<FormField<T, ?>> fields) {
        this.fields = fields;
    }

    @SafeVarargs
    public static <T> FormBinding<T> of(FormField<T, ?>... fields) {
        var names = new HashSet<String>();
        for (FormField<T, ?> field : fields) {
            if (!names.add(field.name())) {
                throw new IllegalArgumentException("two fields named \"" + field.name() + "\" in one form");
            }
        }
        return new FormBinding<>(List.of(fields));
    }

    /**
     * A rule across fields, checked once every field is valid; {@code message}
     * goes above the form when {@code rule} says no.
     */
    public FormBinding<T> check(Predicate<FormValues> rule, String message) {
        crossFieldRules.add(new CrossFieldRule(null, Objects.requireNonNull(rule, "rule"),
                Objects.requireNonNull(message, "message")));
        return this;
    }

    /** {@link #check(Predicate, String)} with the message on {@code field}. */
    public FormBinding<T> check(FormField<T, ?> field, Predicate<FormValues> rule, String message) {
        if (!fields.contains(field)) throw new IllegalArgumentException("\"" + field.name() + "\" is not a field of this form");
        crossFieldRules.add(new CrossFieldRule(field.name(), Objects.requireNonNull(rule, "rule"),
                Objects.requireNonNull(message, "message")));
        return this;
    }

    /** A form state showing the values of {@code object}; a {@code null} object gives empty fields. */
    public FormState stateOf(T object) {
        FormState state = new FormState();
        for (FormField<T, ?> field : fields) state.input(field.name(), field.inputOf(object));
        return state;
    }

    /**
     * Reads this form's values from {@code event} — by their local names, so
     * inside a component too — into {@code state}, converts and checks them.
     * Valid: the messages are cleared and the values returned. Otherwise the
     * messages are in {@code state}, the input stays as sent, and the result
     * is empty.
     */
    public Optional<FormValues> submit(UiEvent event, FormState state) {
        for (FormField<T, ?> field : fields) state.input(field.name(), field.inputSentWith(event));
        state.clearErrors();
        Map<String, Object> values = new LinkedHashMap<>();
        for (FormField<T, ?> field : fields) {
            String message = field.read(state.input(field.name()), values);
            if (message != null) state.fieldError(field.name(), message);
        }
        if (state.hasErrors()) return Optional.empty();
        FormValues valid = new FormValues(values);
        for (CrossFieldRule rule : crossFieldRules) {
            if (rule.test().test(valid)) continue;
            if (rule.fieldName() == null) {
                if (state.formError() == null) state.formError(rule.message());
            } else if (state.fieldError(rule.fieldName()) == null) {
                state.fieldError(rule.fieldName(), rule.message());
            }
        }
        return state.hasErrors() ? Optional.empty() : Optional.of(valid);
    }

    /** The fields as {@code state} shows them, each id spelled by {@code id}. */
    List<UiField> fields(FormState state, UnaryOperator<String> id) {
        return fields.stream().map(field -> field.render(id.apply(field.name()), state)).toList();
    }
}
