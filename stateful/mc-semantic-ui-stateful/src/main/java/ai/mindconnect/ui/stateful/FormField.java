package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiField.FieldType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * One field of a {@link FormBinding}: its name — the field's local id and
 * form name —, label and kind, how to read its value of type {@code V} from
 * an object {@code T}, and the rules the value must pass. Declare it once as
 * a constant; it is also the key to the value in {@link FormValues#get}.
 *
 * <pre>{@code
 * static final FormField<Product, BigDecimal> PRICE =
 *         FormField.decimal("price", "Price", Product::price).required().min(BigDecimal.ZERO);
 * }</pre>
 *
 * <p>Values are read in the browser's own wire format, the same in every
 * locale: {@code 1234.5} for a number, {@code yyyy-MM-dd} for a date,
 * {@code HH:mm} for a time. Input that cannot be read is a field error, and
 * the text stays in the field. An empty field is {@code null} — {@code ""}
 * for text kinds, {@code false} for a checkbox, an empty list for a
 * multi-select —, and every rule but {@link #required()} lets it pass.
 */
public final class FormField<T, V> {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]+");
    private static final Set<FieldType> ORDERED_KINDS = Set.of(
            FieldType.NUMBER, FieldType.CURRENCY, FieldType.PERCENT, FieldType.DATE, FieldType.TIME, FieldType.DATETIME);
    private static final Set<FieldType> TEXT_KINDS = Set.of(
            FieldType.TEXT, FieldType.TEXTAREA, FieldType.PASSWORD, FieldType.RICHTEXT, FieldType.HIDDEN);
    private static final DateTimeFormatter MINUTES = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    private interface Conversion<V> {
        /** The value of an input; throws a {@link RuntimeException} when it cannot be read. */
        V read(Object input);

        /** The input that shows {@code value}. */
        Object write(V value);
    }

    private record Rule<V>(Predicate<V> test, String message) { }

    private final String name;
    private final String label;
    private final FieldType kind;
    private final Function<T, V> getter;
    private final Conversion<V> conversion;
    private final List<UiField.Option> options;
    private String conversionError;
    private boolean required;
    private String requiredMessage = "Required.";
    private V min;
    private V max;
    private final List<Rule<V>> rules = new ArrayList<>();
    private Consumer<UiField> customization = field -> { };

    private FormField(String name, String label, FieldType kind, Function<T, V> getter, Conversion<V> conversion,
                      List<UiField.Option> options, String conversionError) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("a field name is made of letters, digits, '-' and '_', got \"" + name + "\"");
        }
        this.name = name;
        this.label = label;
        this.kind = kind;
        this.getter = Objects.requireNonNull(getter, "getter");
        this.conversion = conversion;
        this.options = options;
        this.conversionError = conversionError != null ? conversionError : "Cannot read this value.";
    }

    // ── kinds ──────────────────────────────────────────────────────────────

    /** A single line of text; surrounding spaces are dropped. */
    public static <T> FormField<T, String> text(String name, String label, Function<T, String> getter) {
        return new FormField<>(name, label, FieldType.TEXT, getter, text(true), null, null);
    }

    public static <T> FormField<T, String> textarea(String name, String label, Function<T, String> getter) {
        return new FormField<>(name, label, FieldType.TEXTAREA, getter, text(false), null, null);
    }

    public static <T> FormField<T, String> password(String name, String label, Function<T, String> getter) {
        return new FormField<>(name, label, FieldType.PASSWORD, getter, text(false), null, null);
    }

    /** Formatted text as HTML, exactly as the editor sends it; sanitising it is the application's business. */
    public static <T> FormField<T, String> richtext(String name, String label, Function<T, String> getter) {
        return new FormField<>(name, label, FieldType.RICHTEXT, getter, text(false), null, null);
    }

    /** A value that rides along unseen, such as a version. */
    public static <T> FormField<T, String> hidden(String name, Function<T, String> getter) {
        return new FormField<>(name, null, FieldType.HIDDEN, getter, text(false), null, null);
    }

    public static <T> FormField<T, Integer> integer(String name, String label, Function<T, Integer> getter) {
        return new FormField<T, Integer>(name, label, FieldType.NUMBER, getter, new Conversion<>() {
            public Integer read(Object input) {
                String text = ((String) input).strip();
                return text.isEmpty() ? null : Integer.valueOf(text);
            }

            public Object write(Integer value) {
                return value.toString();
            }
        }, null, "Enter a whole number.").customize(field -> field.step("1"));
    }

    public static <T> FormField<T, BigDecimal> decimal(String name, String label, Function<T, BigDecimal> getter) {
        return decimal(name, label, FieldType.NUMBER, getter);
    }

    public static <T> FormField<T, BigDecimal> currency(String name, String label, Function<T, BigDecimal> getter) {
        return decimal(name, label, FieldType.CURRENCY, getter);
    }

    public static <T> FormField<T, BigDecimal> percent(String name, String label, Function<T, BigDecimal> getter) {
        return decimal(name, label, FieldType.PERCENT, getter);
    }

    /** A checkbox. {@link #required()} means it must be ticked. */
    public static <T> FormField<T, Boolean> bool(String name, String label, Function<T, Boolean> getter) {
        return new FormField<>(name, label, FieldType.BOOLEAN, getter, new Conversion<>() {
            public Boolean read(Object input) {
                return Boolean.valueOf((String) input);
            }

            public Object write(Boolean value) {
                return value.toString();
            }
        }, null, null);
    }

    public static <T> FormField<T, LocalDate> date(String name, String label, Function<T, LocalDate> getter) {
        return new FormField<>(name, label, FieldType.DATE, getter,
                temporal(LocalDate::parse, LocalDate::toString), null, "Enter a date.");
    }

    /** A time of day, shown to the minute unless the value has seconds. */
    public static <T> FormField<T, LocalTime> time(String name, String label, Function<T, LocalTime> getter) {
        return new FormField<>(name, label, FieldType.TIME, getter, temporal(LocalTime::parse,
                t -> t.truncatedTo(ChronoUnit.MINUTES).equals(t) ? String.format("%02d:%02d", t.getHour(), t.getMinute())
                        : t.toString()), null, "Enter a time.");
    }

    /** A date and time of day, shown to the minute unless the value has seconds. */
    public static <T> FormField<T, LocalDateTime> dateTime(String name, String label, Function<T, LocalDateTime> getter) {
        return new FormField<>(name, label, FieldType.DATETIME, getter, temporal(LocalDateTime::parse,
                t -> t.truncatedTo(ChronoUnit.MINUTES).equals(t) ? MINUTES.format(t) : t.toString()),
                null, "Enter a date and time.");
    }

    /** One of {@code options}, by its value; anything else is a field error. */
    public static <T> FormField<T, String> select(String name, String label, Function<T, String> getter,
                                                  List<UiField.Option> options) {
        Set<String> allowed = optionValues(options);
        return new FormField<>(name, label, FieldType.SELECT, getter, new Conversion<>() {
            public String read(Object input) {
                String value = (String) input;
                if (value.isEmpty()) return null;
                if (!allowed.contains(value)) throw new IllegalArgumentException(value);
                return value;
            }

            public Object write(String value) {
                return value;
            }
        }, List.copyOf(options), "Pick one of the options.");
    }

    /** Any of {@code options}, by their values, in the order sent. */
    @SuppressWarnings("unchecked")
    public static <T> FormField<T, List<String>> multiselect(String name, String label, Function<T, List<String>> getter,
                                                             List<UiField.Option> options) {
        Set<String> allowed = optionValues(options);
        return new FormField<>(name, label, FieldType.MULTISELECT, getter, new Conversion<>() {
            public List<String> read(Object input) {
                List<String> values = List.copyOf((List<String>) input);
                if (!allowed.containsAll(values)) throw new IllegalArgumentException(values.toString());
                return values;
            }

            public Object write(List<String> value) {
                return List.copyOf(value);
            }
        }, List.copyOf(options), "Pick from the options.");
    }

    // ── rules ──────────────────────────────────────────────────────────────

    /** The field must not be empty — a checkbox must be ticked. Marks the field required on screen. */
    public FormField<T, V> required() {
        this.required = true;
        return this;
    }

    public FormField<T, V> required(String message) {
        this.requiredMessage = Objects.requireNonNull(message, "message");
        return required();
    }

    /** For numbers, dates and times: not below {@code min}. Also the control's {@code min}. */
    public FormField<T, V> min(V min) {
        return min(min, (dateLike() ? "Must not be before " : "Must be at least ") + conversion.write(min) + ".");
    }

    public FormField<T, V> min(V min, String message) {
        requireOrdered("min");
        this.min = Objects.requireNonNull(min, "min");
        return check(value -> compare(value, min) >= 0, message);
    }

    /** For numbers, dates and times: not above {@code max}. Also the control's {@code max}. */
    public FormField<T, V> max(V max) {
        return max(max, (dateLike() ? "Must not be after " : "Must be at most ") + conversion.write(max) + ".");
    }

    public FormField<T, V> max(V max, String message) {
        requireOrdered("max");
        this.max = Objects.requireNonNull(max, "max");
        return check(value -> compare(value, max) <= 0, message);
    }

    /** For text: at least {@code length} characters. */
    public FormField<T, V> minLength(int length) {
        return minLength(length, "At least " + length + " characters.");
    }

    public FormField<T, V> minLength(int length, String message) {
        requireText("minLength");
        return check(value -> ((String) value).length() >= length, message);
    }

    /** For text: at most {@code length} characters. */
    public FormField<T, V> maxLength(int length) {
        return maxLength(length, "At most " + length + " characters.");
    }

    public FormField<T, V> maxLength(int length, String message) {
        requireText("maxLength");
        return check(value -> ((String) value).length() <= length, message);
    }

    /** For text: the whole value matches {@code regex}. */
    public FormField<T, V> pattern(String regex, String message) {
        requireText("pattern");
        Pattern pattern = Pattern.compile(regex);
        return check(value -> pattern.matcher((String) value).matches(), message);
    }

    /** Any rule on the value: {@code message} when {@code rule} says no. Rules run in the order declared. */
    public FormField<T, V> check(Predicate<V> rule, String message) {
        rules.add(new Rule<>(Objects.requireNonNull(rule, "rule"), Objects.requireNonNull(message, "message")));
        return this;
    }

    /** The message when the input cannot be read as a value of this kind. */
    public FormField<T, V> conversionError(String message) {
        this.conversionError = Objects.requireNonNull(message, "message");
        return this;
    }

    /** Adjusts the rendered field — a placeholder, a hint, a step — after the binding has set it up. */
    public FormField<T, V> customize(Consumer<UiField> customization) {
        Objects.requireNonNull(customization, "customization");
        Consumer<UiField> before = this.customization;
        this.customization = field -> {
            before.accept(field);
            customization.accept(field);
        };
        return this;
    }

    public String name() {
        return name;
    }

    // ── what the binding asks ──────────────────────────────────────────────

    String label() {
        return label;
    }

    /** The value of this field on {@code object}. */
    V valueOf(T object) {
        return getter.apply(object);
    }

    /** The input that shows this field's value on {@code object}. */
    Object inputOf(T object) {
        V value = object == null ? null : getter.apply(object);
        return value == null ? emptyInput() : conversion.write(value);
    }

    private Object emptyInput() {
        return switch (kind) {
            case BOOLEAN -> "false";
            case MULTISELECT -> List.of();
            default -> "";
        };
    }

    /** The input this field sent with {@code event}: a checkbox as {@code "true"}/{@code "false"}, a multi-select as a list. */
    Object inputSentWith(UiEvent event) {
        return switch (kind) {
            case BOOLEAN -> Boolean.toString(event.boolValue(name));
            case MULTISELECT -> event.values(name);
            default -> Objects.requireNonNullElse(event.value(name), "");
        };
    }

    /** Converts and checks {@code input}; puts the value into {@code values} and returns {@code null}, or returns the message. */
    String read(Object input, Map<String, Object> values) {
        V value;
        try {
            value = conversion.read(input == null ? emptyInput() : input);
        } catch (RuntimeException unreadable) {
            return conversionError;
        }
        if (isEmpty(value)) {
            if (required) return requiredMessage;
        } else {
            for (Rule<V> rule : rules) {
                if (!rule.test().test(value)) return rule.message();
            }
        }
        values.put(name, value);
        return null;
    }

    UiField render(String id, FormState state) {
        Object input = state.input(name);
        UiField field = new UiField();
        field.setId(id);
        field.setLabel(label);
        field.setFieldType(kind);
        field.setValue(kind == FieldType.BOOLEAN ? "true".equals(input) : input);
        field.setOptions(options);
        field.setEditable(true);
        field.setRequired(required);
        if (min != null) field.setMin(String.valueOf(conversion.write(min)));
        if (max != null) field.setMax(String.valueOf(conversion.write(max)));
        field.setValidationError(state.fieldError(name));
        customization.accept(field);
        return field;
    }

    // ── helpers ────────────────────────────────────────────────────────────

    private static <T> FormField<T, BigDecimal> decimal(String name, String label, FieldType kind,
                                                        Function<T, BigDecimal> getter) {
        return new FormField<T, BigDecimal>(name, label, kind, getter, new Conversion<>() {
            public BigDecimal read(Object input) {
                String text = ((String) input).strip();
                return text.isEmpty() ? null : new BigDecimal(text);
            }

            public Object write(BigDecimal value) {
                return value.toPlainString();
            }
        }, null, "Enter a number.").customize(field -> field.step("any"));
    }

    private static Conversion<String> text(boolean strip) {
        return new Conversion<>() {
            public String read(Object input) {
                return strip ? ((String) input).strip() : (String) input;
            }

            public Object write(String value) {
                return value;
            }
        };
    }

    private static <V> Conversion<V> temporal(Function<String, V> parse, Function<V, String> format) {
        return new Conversion<>() {
            public V read(Object input) {
                String text = ((String) input).strip();
                return text.isEmpty() ? null : parse.apply(text);
            }

            public Object write(V value) {
                return format.apply(value);
            }
        };
    }

    private static Set<String> optionValues(List<UiField.Option> options) {
        return options.stream().map(UiField.Option::getValue).filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private static boolean isEmpty(Object value) {
        return value == null
                || value instanceof String s && s.isBlank()
                || value instanceof Boolean b && !b
                || value instanceof List<?> l && l.isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static <V> int compare(V value, V bound) {
        return ((Comparable<V>) value).compareTo(bound);
    }

    private void requireOrdered(String rule) {
        if (!ORDERED_KINDS.contains(kind)) {
            throw new IllegalStateException(rule + "() is for numbers, dates and times; \"" + name + "\" is " + kind);
        }
    }

    private boolean dateLike() {
        return kind == FieldType.DATE || kind == FieldType.TIME || kind == FieldType.DATETIME;
    }

    private void requireText(String rule) {
        if (!TEXT_KINDS.contains(kind)) {
            throw new IllegalStateException(rule + "() is for text; \"" + name + "\" is " + kind);
        }
    }
}
