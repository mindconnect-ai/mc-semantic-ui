package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiField;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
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
 * <p>{@link #submit} hands the valid values back as {@link FormValues} and
 * leaves the object alone. To have the binding write them — two-way, like
 * Vaadin's {@code Binder} —, give the fields setters and call
 * {@link #writeBeanIfValid}, or declare the binding with {@link #ofRecord}
 * and call {@link #writeRecordIfValid}:
 *
 * <pre>{@code
 * static final FormField<Customer, String> NAME =
 *         FormField.text("name", "Name", Customer::getName, Customer::setName).required();
 * static final FormBinding<Customer> CUSTOMER_FORM = FormBinding.of(NAME, EMAIL);
 *
 * // click: if (CUSTOMER_FORM.writeBeanIfValid(e, s.form, customer)) customers.save(customer);
 * }</pre>
 *
 * <p><b>The bean in the state.</b> A view may keep the bean it edits in its
 * own state, next to the form state, and show it with
 * {@code form(id, binding, formState, bean)}: the fields show the bean,
 * except while the form has messages — then they show the input as typed, so
 * nothing the user entered is lost. Input that fails a rule never reaches
 * the bean. With {@link #validateOnChange()} each field is checked as the
 * user leaves it, and a valid value goes into the bean at once.
 *
 * <p>Declare the binding once and share it as a constant.
 */
public final class FormBinding<T> {

    private record CrossFieldRule(String fieldName, Predicate<FormValues> test, String message) { }

    private final List<FormField<T, ?>> fields;
    private final List<CrossFieldRule> crossFieldRules = new ArrayList<>();
    /** A row's part of a form: a rule that reads a field the row does not have is skipped. */
    private boolean partOfAForm;
    /** How to build a record from the values; {@code null} unless declared with {@link #ofRecord}. */
    private final RecordWriter<T> recordWriter;
    private boolean validateOnChange;
    private FormValidator<T> validator;

    private FormBinding(List<FormField<T, ?>> fields, Class<T> recordType) {
        this.fields = fields;
        this.recordWriter = recordType == null ? null : new RecordWriter<>(recordType, fields);
    }

    @SafeVarargs
    public static <T> FormBinding<T> of(FormField<T, ?>... fields) {
        return new FormBinding<>(distinct(fields), null);
    }

    /**
     * A binding for a record, so {@link #writeRecord} can build one: every
     * field names a component of {@code type} and holds a value of its type.
     * Checked here, not at the first submit — a field naming no component, a
     * {@code BigDecimal} for a {@code long}, a field that can be left empty
     * for a primitive component (mark it {@code required()}) all fail now.
     */
    @SafeVarargs
    public static <T extends Record> FormBinding<T> ofRecord(Class<T> type, FormField<T, ?>... fields) {
        return new FormBinding<>(distinct(fields), Objects.requireNonNull(type, "type"));
    }

    @SafeVarargs
    private static <T> List<FormField<T, ?>> distinct(FormField<T, ?>... fields) {
        var names = new HashSet<String>();
        for (FormField<T, ?> field : fields) {
            if (!names.add(field.name())) {
                throw new IllegalArgumentException("two fields named \"" + field.name() + "\" in one form");
            }
        }
        return List.of(fields);
    }

    /**
     * Checks each field as the user leaves it, not only on submit: the field
     * gets a change listener that sends just its own value — one small
     * request per changed field —, its message appears or goes, and, in a
     * form shown with a bean ({@code form(id, binding, formState, bean)}), a
     * valid value is written into the bean. Rules across fields wait for the
     * submit. Off by default; needs the SPA, a page without script sends
     * nothing on change.
     */
    public FormBinding<T> validateOnChange() {
        this.validateOnChange = true;
        return this;
    }

    /**
     * Adds checks beyond the fields' own rules — a validation library's, see
     * {@link FormValidator} for when each runs. One per binding.
     */
    public FormBinding<T> validateWith(FormValidator<T> validator) {
        Objects.requireNonNull(validator, "validator");
        if (this.validator != null) throw new IllegalStateException("this form already has a validator: " + this.validator);
        this.validator = validator;
        return this;
    }

    /** The fields, in the order declared. */
    public List<FormField<T, ?>> fields() {
        return fields;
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
            String message = read(field, state.input(field.name()), values);
            if (message != null) state.fieldError(field.name(), message);
        }
        if (state.hasErrors()) return Optional.empty();
        FormValues valid = new FormValues(values);
        for (CrossFieldRule rule : crossFieldRules) {
            try {
                if (rule.test().test(valid)) continue;
            } catch (FormValues.NotInTheseValues otherField) {
                if (partOfAForm) continue;
                throw otherField;
            }
            if (rule.fieldName() == null) {
                if (state.formError() == null) state.formError(rule.message());
            } else if (state.fieldError(rule.fieldName()) == null) {
                state.fieldError(rule.fieldName(), rule.message());
            }
        }
        return state.hasErrors() ? Optional.empty() : Optional.of(valid);
    }

    // ── two-way ────────────────────────────────────────────────────────────

    /**
     * Writes {@code values} into {@code bean} through the fields' setters, no
     * questions asked. Fields without a setter, and fields the values do not
     * have — a row's carry only its editable columns —, are left alone.
     */
    public void writeBean(FormValues values, T bean) {
        Objects.requireNonNull(bean, "bean");
        for (FormField<T, ?> field : fields) {
            if (field.hasSetter() && values.contains(field.name())) field.writeTo(bean, values.value(field.name()));
        }
    }

    /**
     * {@link #submit} and, only if every check passed, {@link #writeBean}:
     * like Vaadin's {@code writeBeanIfValid}. Returns whether it wrote. On
     * any message the bean is untouched and the input stays as sent; after a
     * write the form state shows what the bean now holds.
     */
    public boolean writeBeanIfValid(UiEvent event, FormState state, T bean) {
        Objects.requireNonNull(bean, "bean");
        return submit(event, state).map(values -> writeBeanIfValid(values, state, bean)).orElse(false);
    }

    /**
     * Writes values that already passed the fields' checks — a row's from
     * {@code onRowSave} — into {@code bean}, then asks the validator about the
     * whole bean ({@link FormValidator#validateObject}); with messages the
     * written fields are set back and the messages go into {@code state}.
     * Returns whether the bean keeps the values.
     */
    public boolean writeBeanIfValid(FormValues values, FormState state, T bean) {
        Objects.requireNonNull(bean, "bean");
        Map<FormField<T, ?>, Object> before = new LinkedHashMap<>();
        for (FormField<T, ?> field : fields) {
            if (field.hasSetter() && values.contains(field.name())) before.put(field, field.valueOf(bean));
        }
        writeBean(values, bean);
        if (rejected(bean, values, state)) {
            before.forEach((field, value) -> field.writeTo(bean, value));
            return false;
        }
        showValuesOf(bean, values, state);
        return true;
    }

    /** {@link #writeRecord(FormValues, Object)} without an existing record. */
    public T writeRecord(FormValues values) {
        return writeRecord(values, null);
    }

    /**
     * A new record from {@code values}, like Vaadin's {@code writeRecord}:
     * components with a field take its value, every other component is
     * copied from {@code existing} — a copy with changes. Without an existing
     * record those are {@code null}, {@code 0} or {@code false}. Needs a
     * binding declared with {@link #ofRecord}.
     */
    public T writeRecord(FormValues values, T existing) {
        if (recordWriter == null) {
            throw new IllegalStateException("writeRecord needs a binding declared with FormBinding.ofRecord(type, ...)");
        }
        return recordWriter.write(values, existing);
    }

    /**
     * {@link #submit} and, only if every check passed, {@link #writeRecord}
     * — a copy of {@code existing} with the form's values, or a new record
     * when it is {@code null}. Empty on any message, the input then stays as
     * sent.
     */
    public Optional<T> writeRecordIfValid(UiEvent event, FormState state, T existing) {
        return submit(event, state).flatMap(values -> writeRecordIfValid(values, state, existing));
    }

    /**
     * {@link #writeRecordIfValid(UiEvent, FormState, Object)} for values that
     * already passed the fields' checks; the validator still sees the record.
     */
    public Optional<T> writeRecordIfValid(FormValues values, FormState state, T existing) {
        T record = writeRecord(values, existing);
        if (rejected(record, values, state)) return Optional.empty();
        showValuesOf(record, values, state);
        return Optional.of(record);
    }

    /**
     * Whether the input in {@code state} — as last sent, or read from an
     * object — means other values than {@code object} holds, like Vaadin's
     * {@code hasChanges}. Input that cannot be read counts as a change; an
     * empty field matches an empty value.
     */
    public boolean hasChanges(FormState state, T object) {
        for (FormField<T, ?> field : fields) {
            Object input = state.input(field.name());
            if (input != null && !field.showsValueOf(input, object)) return true;
        }
        return false;
    }

    // ── what the part asks ─────────────────────────────────────────────────

    /**
     * The part of this form made of {@code part}'s fields — a table row's
     * editable columns —, with this form's validator and its rules: those
     * across the whole form, and those with their message on one of
     * {@code part}; a rule that reads a field outside {@code part} is skipped.
     */
    FormBinding<T> part(List<FormField<T, ?>> part) {
        for (FormField<T, ?> field : part) {
            if (!fields.contains(field)) {
                throw new IllegalArgumentException("\"" + field.name() + "\" is not a field of the form the table is edited with");
            }
        }
        FormBinding<T> row = new FormBinding<>(List.copyOf(part), null);
        row.partOfAForm = true;
        row.validator = validator;
        for (CrossFieldRule rule : crossFieldRules) {
            if (rule.fieldName() == null || part.stream().anyMatch(f -> f.name().equals(rule.fieldName()))) {
                row.crossFieldRules.add(rule);
            }
        }
        return row;
    }

    boolean validatesOnChange() {
        return validateOnChange;
    }

    /**
     * {@code field} changed on its own: its input is read from {@code event},
     * converted and checked, its message set or cleared and, valid and with a
     * {@code bean}, its value written there.
     */
    void changed(FormField<T, ?> field, UiEvent event, FormState state, T bean) {
        Object input = field.inputSentWith(event);
        state.input(field.name(), input);
        state.clearFieldError(field.name());
        Map<String, Object> values = new LinkedHashMap<>();
        String message = read(field, input, values);
        if (message != null) {
            state.fieldError(field.name(), message);
        } else if (bean != null && field.hasSetter()) {
            field.writeTo(bean, values.get(field.name()));
            state.input(field.name(), field.inputOf(bean));
        }
    }

    /** The fields as {@code state} shows them, each id spelled by {@code id}. */
    List<UiField> fields(FormState state, UnaryOperator<String> id) {
        List<UiField> rendered = new ArrayList<>();
        render(state, null, id, (field, ui) -> rendered.add(ui));
        return rendered;
    }

    /**
     * The fields showing {@code bean}, or — while {@code state} has messages,
     * or for a field it has no input of — the input as typed. {@code bean}
     * may be {@code null}: then always the input.
     */
    void render(FormState state, T bean, UnaryOperator<String> id, BiConsumer<FormField<T, ?>, UiField> sink) {
        boolean showInput = bean == null || state.hasErrors();
        for (FormField<T, ?> field : fields) {
            Object input = state.input(field.name());
            Object shown = showInput && (input != null || bean == null) ? input : field.inputOf(bean);
            sink.accept(field, renderField(field, id.apply(field.name()), shown, state.fieldError(field.name())));
        }
    }

    /** One field showing {@code input} and {@code error}, adjusted by the validator. */
    UiField renderField(FormField<T, ?> field, String id, Object input, String error) {
        return field.render(id, input, error, ui -> {
            if (validator != null) validator.customize(field, ui);
        });
    }

    /** Converts and checks one field — its own rules, then the validator's; puts the value into {@code values} or returns the message. */
    private String read(FormField<T, ?> field, Object input, Map<String, Object> values) {
        String message = field.read(input, values);
        if (message != null || validator == null) return message;
        message = validator.validateField(field, values.get(field.name()));
        if (message != null) values.remove(field.name());
        return message;
    }

    /**
     * Whether the validator has messages on {@code object}; they go into
     * {@code state}: on a field the values have, otherwise above the form.
     */
    private boolean rejected(T object, FormValues values, FormState state) {
        if (validator == null) return false;
        Map<String, String> messages = validator.validateObject(object);
        if (messages == null || messages.isEmpty()) return false;
        messages.forEach((name, message) -> {
            if (name != null && values.contains(name) && fields.stream().anyMatch(f -> f.name().equals(name))) {
                if (state.fieldError(name) == null) state.fieldError(name, message);
            } else if (state.formError() == null) {
                state.formError(message);
            }
        });
        return true;
    }

    /** After a write: the inputs of the written fields show what {@code object} holds now. */
    private void showValuesOf(T object, FormValues values, FormState state) {
        for (FormField<T, ?> field : fields) {
            if (values.contains(field.name())) state.input(field.name(), field.inputOf(object));
        }
    }
}
