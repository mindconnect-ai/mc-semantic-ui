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
 * A form declared once: its {@link FormField}s, read from — and written
 * into — an object of type {@code T}, and rules across fields. A view or
 * component shows it over an object of its model, {@code form(FORM, customer)};
 * a listener reads it back:
 *
 * <pre>{@code
 * static final FormField<Customer, String> NAME =
 *         FormField.text("name", "Name", Customer::getName, Customer::setName).required();
 * static final FormBinding<Customer> FORM = FormBinding.of(NAME, EMAIL);
 *
 * form(FORM, model.customer).action(on(UiAction.primary("Save")).click(e -> {
 *     if (FORM.writeBeanIfValid(e, model.customer)) customers.save(model.customer);
 * }));
 * }</pre>
 *
 * <p>Input that does not reach the object — text that cannot be read, a
 * value a rule refuses — is kept by the framework next to the model, with
 * its message, and shown in place of the object's value until the user fixes
 * it; the object only ever holds valid values. For a record, declare the
 * binding with {@link #ofRecord} and assign what {@link #writeRecordIfValid}
 * returns: {@code FORM.writeRecordIfValid(e, model.product).ifPresent(p -> model.product = p)}.
 * With {@link #validateOnChange()} each field is checked as the user leaves
 * it, and a valid value goes into a bean at once.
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
    FormState stateOf(T object) {
        FormState state = new FormState();
        for (FormField<T, ?> field : fields) state.input(field.name(), field.inputOf(object));
        return state;
    }

    /**
     * Reads this form's values from {@code event} — the event of a listener
     * of the part that shows the form —, converts and checks them. Valid: the
     * values, and the form shows its object again. Otherwise empty, and the
     * form keeps the input as sent, with the messages.
     */
    public Optional<FormValues> submit(UiEvent event) {
        FormState state = pendingOf(event);
        Optional<FormValues> values = submitInto(event, state);
        if (values.isPresent()) settled(event);
        return values;
    }

    /** {@link #submit(UiEvent)} into {@code state}: the input as sent, the messages, the values when valid. */
    Optional<FormValues> submitInto(UiEvent event, FormState state) {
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

    /**
     * Puts {@code message} on {@code field} of the form {@code event} was read
     * from — for what only the caller can tell after a valid submit, such as
     * a SKU that is already taken. The form shows the input as sent again.
     */
    public void fieldError(UiEvent event, FormField<T, ?> field, String message) {
        if (!fields.contains(field)) throw new IllegalArgumentException("\"" + field.name() + "\" is not a field of this form");
        keepInput(event).fieldError(field.name(), message);
    }

    /** {@link #fieldError(UiEvent, FormField, String)} above the fields, for what belongs to no single field. */
    public void formError(UiEvent event, String message) {
        keepInput(event).formError(message);
    }

    private FormState keepInput(UiEvent event) {
        FormState state = pendingOf(event);
        for (FormField<T, ?> field : fields) {
            if (!state.hasInput(field.name())) state.input(field.name(), field.inputSentWith(event));
        }
        return state;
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
     * {@link #submit} and, only if every check passed — the validator's on
     * the whole bean too —, {@link #writeBean}: like Vaadin's
     * {@code writeBeanIfValid}. Returns whether it wrote; on any message the
     * bean is untouched and the form keeps the input as sent.
     */
    public boolean writeBeanIfValid(UiEvent event, T bean) {
        Objects.requireNonNull(bean, "bean");
        FormState state = pendingOf(event);
        Optional<FormValues> values = submitInto(event, state);
        if (values.isEmpty() || !writeBeanIfValid(values.get(), state, bean)) return false;
        settled(event);
        return true;
    }

    /**
     * Writes values that already passed the fields' checks — a row's, from a
     * table's row save — into {@code bean}, then asks the validator about the
     * whole bean ({@link FormValidator#validateObject}); with messages the
     * written fields are set back and the messages go to {@code errors}.
     * Returns whether the bean keeps the values.
     */
    public boolean writeBeanIfValid(FormValues values, FormErrors errors, T bean) {
        Objects.requireNonNull(bean, "bean");
        Map<FormField<T, ?>, Object> before = new LinkedHashMap<>();
        for (FormField<T, ?> field : fields) {
            if (field.hasSetter() && values.contains(field.name())) before.put(field, field.valueOf(bean));
        }
        writeBean(values, bean);
        if (rejected(bean, values, errors)) {
            before.forEach((field, value) -> field.writeTo(bean, value));
            return false;
        }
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
     * when it is {@code null}. Assign it where the record was:
     * {@code .ifPresent(p -> model.product = p)}. Empty on any message, the
     * form then keeps the input as sent.
     */
    public Optional<T> writeRecordIfValid(UiEvent event, T existing) {
        FormState state = pendingOf(event);
        Optional<T> record = submitInto(event, state).flatMap(values -> writeRecordIfValid(values, state, existing));
        if (record.isPresent()) settled(event);
        return record;
    }

    /**
     * {@link #writeRecordIfValid(UiEvent, Object)} for values that already
     * passed the fields' checks — a row's —; the validator still sees the
     * record, its messages go to {@code errors}.
     */
    public Optional<T> writeRecordIfValid(FormValues values, FormErrors errors, T existing) {
        T record = writeRecord(values, existing);
        return rejected(record, values, errors) ? Optional.empty() : Optional.of(record);
    }

    /**
     * Whether the form, as {@code event} sent it — or as it keeps it, for a
     * field the event did not send —, means other values than {@code object}
     * holds, like Vaadin's {@code hasChanges}. Input that cannot be read
     * counts as a change; an empty field matches an empty value.
     */
    public boolean hasChanges(UiEvent event, T object) {
        PageForms forms = event.forms();
        FormState kept = forms == null ? null : forms.kept(forms.formIdOf(event.scope(), this));
        for (FormField<T, ?> field : fields) {
            Object input = event.has(field.name()) ? field.inputSentWith(event)
                    : kept == null ? null : kept.input(field.name());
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
     * converted and checked. Valid, it goes into a bean through the field's
     * setter; otherwise — or for a record — {@code state} keeps it, with its
     * message.
     */
    void changed(FormField<T, ?> field, UiEvent event, FormState state, T bean) {
        Object input = field.inputSentWith(event);
        state.clearFieldError(field.name());
        Map<String, Object> values = new LinkedHashMap<>();
        String message = read(field, input, values);
        if (message != null) {
            state.input(field.name(), input);
            state.fieldError(field.name(), message);
        } else if (field.hasSetter()) {
            field.writeTo(bean, values.get(field.name()));
            state.removeInput(field.name());
        } else {
            state.input(field.name(), input);
        }
    }

    /**
     * The fields showing {@code bean}, or the input {@code kept} has for a
     * field, with {@code kept}'s messages; {@code kept} may be {@code null}.
     */
    void render(FormState kept, T bean, UnaryOperator<String> id, BiConsumer<FormField<T, ?>, UiField> sink) {
        for (FormField<T, ?> field : fields) {
            Object shown = kept != null && kept.hasInput(field.name()) ? kept.input(field.name()) : field.inputOf(bean);
            sink.accept(field, renderField(field, id.apply(field.name()), shown,
                    kept == null ? null : kept.fieldError(field.name())));
        }
    }

    /** A fingerprint of what the fields show of {@code bean}: kept input belongs to the bean it was typed over. */
    String basisOf(T bean) {
        List<Object> shown = new ArrayList<>();
        for (FormField<T, ?> field : fields) shown.add(field.inputOf(bean));
        return Integer.toHexString(shown.hashCode());
    }

    private FormState pendingOf(UiEvent event) {
        PageForms forms = event.forms();
        return forms == null ? new FormState() : forms.pendingFor(forms.formIdOf(event.scope(), this));
    }

    private void settled(UiEvent event) {
        PageForms forms = event.forms();
        if (forms != null) forms.drop(forms.formIdOf(event.scope(), this));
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
     * Whether the validator has messages on {@code object}; they go to
     * {@code errors}: on a field the values have, otherwise above the form.
     */
    private boolean rejected(T object, FormValues values, FormErrors errors) {
        if (validator == null) return false;
        Map<String, String> messages = validator.validateObject(object);
        if (messages == null || messages.isEmpty()) return false;
        boolean aboveTheForm = false;
        for (Map.Entry<String, String> entry : messages.entrySet()) {
            String name = entry.getKey();
            if (name != null && values.contains(name) && fields.stream().anyMatch(f -> f.name().equals(name))) {
                errors.fieldError(name, entry.getValue());
            } else if (!aboveTheForm) {
                errors.formError(entry.getValue());
                aboveTheForm = true;
            }
        }
        return true;
    }
}
