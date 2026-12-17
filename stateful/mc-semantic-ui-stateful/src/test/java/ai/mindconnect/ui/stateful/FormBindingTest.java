package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiField.FieldType;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Declaring, rendering, converting and checking a bound form, without the engine: the kept input is a plain {@link FormState} here. */
class FormBindingTest {

    record Event(String title, Integer seats, BigDecimal fee, LocalDate day, LocalTime start, LocalDateTime opens,
                 Boolean published, String room, List<String> tags) { }

    /** A mutable bean, the other kind of target. */
    static class Guest {
        private String name;
        private Integer age;

        String getName() { return name; }
        void setName(String name) { this.name = name; }
        Integer getAge() { return age; }
        void setAge(Integer age) { this.age = age; }
    }

    static final List<UiField.Option> ROOMS = List.of(UiField.Option.of("a", "Room A"), UiField.Option.of("b", "Room B"));

    static final FormField<Event, String> TITLE = FormField.text("title", "Title", Event::title);
    static final FormField<Event, Integer> SEATS = FormField.integer("seats", "Seats", Event::seats);
    static final FormField<Event, BigDecimal> FEE = FormField.decimal("fee", "Fee", Event::fee);
    static final FormField<Event, LocalDate> DAY = FormField.date("day", "Day", Event::day);
    static final FormField<Event, LocalTime> START = FormField.time("start", "Start", Event::start);
    static final FormField<Event, LocalDateTime> OPENS = FormField.dateTime("opens", "Opens", Event::opens);
    static final FormField<Event, Boolean> PUBLISHED = FormField.bool("published", "Published", Event::published);
    static final FormField<Event, String> ROOM = FormField.select("room", "Room", Event::room, ROOMS);
    static final FormField<Event, List<String>> TAGS = FormField.multiselect("tags", "Tags", Event::tags,
            List.of(UiField.Option.of("x", "X"), UiField.Option.of("y", "Y")));

    static final FormBinding<Event> EVENT_FORM = FormBinding.of(TITLE, SEATS, FEE, DAY, START, OPENS, PUBLISHED, ROOM, TAGS);

    static final Event SAMPLE = new Event("Launch", 40, new BigDecimal("12.50"), LocalDate.of(2026, 3, 1),
            LocalTime.of(9, 30), LocalDateTime.of(2026, 2, 1, 8, 0), true, "b", List.of("y"));

    private static UiEvent submitted(Map<String, Object> payload) {
        return new UiEvent("save", "click", null, payload, List.of(), null);
    }

    private static Map<String, Object> payload(Object... nameValue) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < nameValue.length; i += 2) map.put((String) nameValue[i], nameValue[i + 1]);
        return map;
    }

    /** One field alone, submitted with {@code input}. */
    private static <V> Optional<FormValues> submitOne(FormField<Object, V> field, Object input, FormState state) {
        return FormBinding.of(field).submitInto(submitted(input == null ? Map.of() : Map.of(field.name(), input)), state);
    }

    private static <V> V valueOf(FormField<Object, V> field, Object input) {
        FormState state = new FormState();
        return submitOne(field, input, state).orElseThrow(() -> new AssertionError(state.fieldError(field.name()))).get(field);
    }

    private static <V> String errorOf(FormField<Object, V> field, Object input) {
        FormState state = new FormState();
        assertThat(submitOne(field, input, state)).isEmpty();
        return state.fieldError(field.name());
    }

    private static <V> Function<Object, V> none() {
        return o -> null;
    }

    @Nested
    class Conversion {

        @Test
        void textIsStrippedOnASingleLineOnly() {
            assertThat(valueOf(FormField.text("t", "T", none()), "  a b  ")).isEqualTo("a b");
            assertThat(valueOf(FormField.textarea("t", "T", none()), "  a\nb  ")).isEqualTo("  a\nb  ");
            assertThat(valueOf(FormField.password("t", "T", none()), " secret ")).isEqualTo(" secret ");
            assertThat(valueOf(FormField.richtext("t", "T", none()), "<b>x</b>")).isEqualTo("<b>x</b>");
            assertThat(valueOf(FormField.hidden("t", none()), "v7")).isEqualTo("v7");
            assertThat(valueOf(FormField.text("t", "T", none()), null)).isEmpty();
        }

        @Test
        void integers() {
            assertThat(valueOf(FormField.integer("n", "N", none()), " 42 ")).isEqualTo(42);
            assertThat(valueOf(FormField.integer("n", "N", none()), "")).isNull();
            assertThat(errorOf(FormField.integer("n", "N", none()), "4.5")).isEqualTo("Enter a whole number.");
            assertThat(errorOf(FormField.integer("n", "N", none()), "abc")).isEqualTo("Enter a whole number.");
        }

        @Test
        void decimalsInTheBrowsersWireFormat() {
            assertThat(valueOf(FormField.decimal("d", "D", none()), "12.50")).isEqualByComparingTo("12.5");
            assertThat(valueOf(FormField.currency("d", "D", none()), "-3")).isEqualByComparingTo("-3");
            assertThat(valueOf(FormField.percent("d", "D", none()), "")).isNull();
            assertThat(errorOf(FormField.decimal("d", "D", none()), "12,50")).isEqualTo("Enter a number.");
            assertThat(errorOf(FormField.decimal("d", "D", none()).conversionError("Zahl bitte."), "x")).isEqualTo("Zahl bitte.");
        }

        @Test
        void checkboxes() {
            assertThat(valueOf(FormField.bool("b", "B", none()), true)).isTrue();
            assertThat(valueOf(FormField.bool("b", "B", none()), "on")).isTrue();
            // A no-script form post leaves an unticked box out.
            assertThat(valueOf(FormField.bool("b", "B", none()), null)).isFalse();
        }

        @Test
        void datesAndTimes() {
            assertThat(valueOf(FormField.date("d", "D", none()), "2026-03-01")).isEqualTo(LocalDate.of(2026, 3, 1));
            assertThat(valueOf(FormField.time("t", "T", none()), "08:15")).isEqualTo(LocalTime.of(8, 15));
            assertThat(valueOf(FormField.dateTime("t", "T", none()), "2026-03-01T08:15"))
                    .isEqualTo(LocalDateTime.of(2026, 3, 1, 8, 15));
            assertThat(valueOf(FormField.date("d", "D", none()), "")).isNull();
            assertThat(errorOf(FormField.date("d", "D", none()), "01.03.2026")).isEqualTo("Enter a date.");
            assertThat(errorOf(FormField.time("t", "T", none()), "25:00")).isEqualTo("Enter a time.");
            assertThat(errorOf(FormField.dateTime("t", "T", none()), "2026-03-01")).isEqualTo("Enter a date and time.");
        }

        @Test
        void selectsTakeOnlyTheirOptions() {
            assertThat(valueOf(FormField.select("r", "R", none(), ROOMS), "a")).isEqualTo("a");
            assertThat(valueOf(FormField.select("r", "R", none(), ROOMS), "")).isNull();
            assertThat(errorOf(FormField.select("r", "R", none(), ROOMS), "z")).isEqualTo("Pick one of the options.");
            assertThat(valueOf(FormField.multiselect("m", "M", none(), ROOMS), List.of("b", "a"))).containsExactly("b", "a");
            // A form post with one choice sends one value, not a list.
            assertThat(valueOf(FormField.multiselect("m", "M", none(), ROOMS), "a")).containsExactly("a");
            assertThat(valueOf(FormField.multiselect("m", "M", none(), ROOMS), null)).isEmpty();
            assertThat(errorOf(FormField.multiselect("m", "M", none(), ROOMS), List.of("a", "z"))).isEqualTo("Pick from the options.");
        }
    }

    @Nested
    class Rules {

        @Test
        void requiredRejectsEmptyAndBlank_aCheckboxMustBeTicked() {
            assertThat(errorOf(FormField.text("t", "T", none()).required(), "   ")).isEqualTo("Required.");
            assertThat(errorOf(FormField.integer("n", "N", none()).required("Wie viele?"), "")).isEqualTo("Wie viele?");
            assertThat(errorOf(FormField.bool("b", "B", none()).required(), null)).isEqualTo("Required.");
            assertThat(errorOf(FormField.multiselect("m", "M", none(), ROOMS).required(), List.of())).isEqualTo("Required.");
            assertThat(valueOf(FormField.bool("b", "B", none()).required(), true)).isTrue();
        }

        @Test
        void minAndMaxForNumbersAndDates() {
            FormField<Object, BigDecimal> fee = FormField.<Object>decimal("fee", "Fee", none())
                    .min(BigDecimal.ZERO).max(new BigDecimal("100"));
            assertThat(errorOf(fee, "-0.01")).isEqualTo("Must be at least 0.");
            assertThat(errorOf(fee, "100.5")).isEqualTo("Must be at most 100.");
            assertThat(valueOf(fee, "100")).isEqualByComparingTo("100");
            FormField<Object, LocalDate> day = FormField.<Object>date("d", "D", none()).min(LocalDate.of(2026, 1, 1));
            assertThat(errorOf(day, "2025-12-31")).isEqualTo("Must not be before 2026-01-01.");
            assertThat(errorOf(FormField.<Object>integer("n", "N", none()).max(3, "Höchstens drei."), "4")).isEqualTo("Höchstens drei.");
        }

        @Test
        void lengthAndPatternForText() {
            assertThat(errorOf(FormField.text("t", "T", none()).minLength(3), "ab")).isEqualTo("At least 3 characters.");
            assertThat(errorOf(FormField.text("t", "T", none()).maxLength(3), "abcd")).isEqualTo("At most 3 characters.");
            assertThat(errorOf(FormField.text("t", "T", none()).pattern("[A-Z]{3}-\\d+", "Like ABC-1."), "abc-1"))
                    .isEqualTo("Like ABC-1.");
            assertThat(valueOf(FormField.text("t", "T", none()).pattern("[A-Z]{3}-\\d+", "Like ABC-1."), "ABC-12")).isEqualTo("ABC-12");
        }

        @Test
        void aCustomRuleWithItsMessage_rulesRunInOrder() {
            FormField<Object, Integer> even = FormField.<Object>integer("n", "N", none())
                    .min(0).check(n -> n % 2 == 0, "Must be even.");
            assertThat(errorOf(even, "3")).isEqualTo("Must be even.");
            assertThat(errorOf(even, "-3")).isEqualTo("Must be at least 0.");
            assertThat(valueOf(even, "4")).isEqualTo(4);
        }

        @Test
        void anEmptyFieldPassesEveryRuleButRequired() {
            assertThat(valueOf(FormField.text("t", "T", none()).minLength(3).pattern("x+", "x!"), "")).isEmpty();
            assertThat(valueOf(FormField.<Object>integer("n", "N", none()).min(5), "")).isNull();
        }

        @Test
        void rulesThatDoNotFitTheKindFailWhenDeclared() {
            assertThatThrownBy(() -> FormField.text("t", "T", none()).min("a")).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> FormField.integer("n", "N", none()).maxLength(3)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> FormField.text("a.b", "T", none())).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> FormBinding.of(FormField.text("t", "T", none()), FormField.text("t", "U", none())))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void crossFieldRulesRunOnceEveryFieldIsValid() {
            FormField<Object, LocalDate> from = FormField.date("from", "From", none());
            FormField<Object, LocalDate> to = FormField.date("to", "To", none());
            FormBinding<Object> range = FormBinding.of(from, to)
                    .check(to, v -> v.get(to) == null || v.get(from) == null || !v.get(to).isBefore(v.get(from)),
                            "Must not be before From.")
                    .check(v -> v.get(from) != null || v.get(to) == null, "Give From when you give To.");
            FormState state = new FormState();

            assertThat(range.submitInto(submitted(payload("from", "2026-03-02", "to", "2026-03-01")), state)).isEmpty();
            assertThat(state.fieldError("to")).isEqualTo("Must not be before From.");

            assertThat(range.submitInto(submitted(payload("from", "", "to", "2026-03-01")), state)).isEmpty();
            assertThat(state.fieldError("to")).isNull();
            assertThat(state.formError()).isEqualTo("Give From when you give To.");

            // A field that cannot be read stops the cross-field rules.
            assertThat(range.submitInto(submitted(payload("from", "x", "to", "2026-03-01")), state)).isEmpty();
            assertThat(state.formError()).isNull();
            assertThat(state.fieldError("from")).isEqualTo("Enter a date.");

            assertThat(range.submitInto(submitted(payload("from", "2026-03-01", "to", "2026-03-01")), state)).isPresent();
            assertThat(state.hasErrors()).isFalse();
        }
    }

    @Nested
    class State {

        @Test
        void theInputStaysAsSentWhenItCannotBeRead_theMessagesGoWhenItCan() {
            FormState state = EVENT_FORM.stateOf(SAMPLE);
            assertThat(EVENT_FORM.submitInto(submitted(payload("title", "Launch", "seats", "forty", "fee", "-")), state)).isEmpty();
            assertThat(state.input("seats")).isEqualTo("forty");
            assertThat(state.fieldError("seats")).isEqualTo("Enter a whole number.");
            assertThat(state.fieldError("fee")).isEqualTo("Enter a number.");
            assertThat(state.fieldError("title")).isNull();

            Optional<FormValues> valid = EVENT_FORM.submitInto(submitted(payload("title", "Launch", "seats", "40")), state);
            assertThat(valid).isPresent();
            assertThat(state.hasErrors()).isFalse();
            assertThat(state.input("seats")).isEqualTo("40");
        }

        @Test
        void initialInputComesFromTheObject() {
            FormState state = EVENT_FORM.stateOf(SAMPLE);
            assertThat(state.input("title")).isEqualTo("Launch");
            assertThat(state.input("seats")).isEqualTo("40");
            assertThat(state.input("fee")).isEqualTo("12.50");
            assertThat(state.input("day")).isEqualTo("2026-03-01");
            assertThat(state.input("start")).isEqualTo("09:30");
            assertThat(state.input("opens")).isEqualTo("2026-02-01T08:00");
            assertThat(state.input("published")).isEqualTo("true");
            assertThat(state.input("room")).isEqualTo("b");
            assertThat(state.input("tags")).isEqualTo(List.of("y"));

            FormState empty = EVENT_FORM.stateOf(null);
            assertThat(empty.input("seats")).isEqualTo("");
            assertThat(empty.input("published")).isEqualTo("false");
            assertThat(empty.input("tags")).isEqualTo(List.of());
        }

        @Test
        void theStateIsSmallPlainJsonAndComesBack() throws Exception {
            // The engine's state mapper sees fields; the FormState says so itself as well.
            ObjectMapper mapper = new ObjectMapper();
            FormState state = new FormState();
            FormBinding.of(FormField.integer("n", "N", none()))
                    .submitInto(submitted(Map.of("n", "abc")), state);
            String json = mapper.writeValueAsString(state);
            assertThat(json).isEqualTo("{\"input\":{\"n\":\"abc\"},\"errors\":{\"n\":\"Enter a whole number.\"}}");
            FormState back = new ObjectMapper().setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY)
                    .readValue(json, FormState.class);
            assertThat(back.input("n")).isEqualTo("abc");
            assertThat(back.fieldError("n")).isEqualTo("Enter a whole number.");
            assertThat(mapper.writeValueAsString(new FormState())).isEqualTo("{}");
        }
    }

    @Nested
    class Rendering {

        @Test
        void fieldsShowTheInputTheMessagesAndTheRules() {
            FormField<Event, BigDecimal> fee = FormField.decimal("fee", "Fee", Event::fee).required().min(BigDecimal.ZERO)
                    .customize(f -> f.step("0.01").hint("in euro"));
            FormBinding<Event> binding = FormBinding.of(TITLE, fee, PUBLISHED, ROOM);
            FormState state = binding.stateOf(SAMPLE).input("fee", "abc");
            state.fieldError("fee", "Enter a number.");

            List<UiField> fields = new java.util.ArrayList<>();
            binding.render(state, null, local -> "editor." + local, (field, ui) -> fields.add(ui));
            assertThat(fields).extracting(UiField::getId)
                    .containsExactly("editor.title", "editor.fee", "editor.published", "editor.room");
            UiField rendered = fields.get(1);
            assertThat(rendered.getFieldType()).isEqualTo(FieldType.NUMBER);
            assertThat(rendered.getValue()).isEqualTo("abc");
            assertThat(rendered.getValidationError()).isEqualTo("Enter a number.");
            assertThat(rendered.isRequired()).isTrue();
            assertThat(rendered.isEditable()).isTrue();
            assertThat(rendered.getMin()).isEqualTo("0");
            assertThat(rendered.getStep()).isEqualTo("0.01");
            assertThat(rendered.getHint()).isEqualTo("in euro");
            assertThat(fields.get(2).getValue()).isEqualTo(true);
            assertThat(fields.get(3).getOptions()).isEqualTo(ROOMS);
            assertThat(fields.get(0).getValidationError()).isNull();
        }
    }

    @Nested
    class Targets {

        static final FormField<Guest, String> NAME = FormField.text("name", "Name", Guest::getName).required();
        static final FormField<Guest, Integer> AGE = FormField.integer("age", "Age", Guest::getAge).min(0);
        static final FormBinding<Guest> GUEST_FORM = FormBinding.of(NAME, AGE);

        @Test
        void aBeanIsReadByItsGettersAndWrittenByItsSetters() {
            Guest guest = new Guest();
            guest.setName("Ann");
            guest.setAge(30);
            FormState state = GUEST_FORM.stateOf(guest);
            assertThat(state.input("name")).isEqualTo("Ann");

            GUEST_FORM.submitInto(submitted(payload("name", "Bea", "age", "31")), state).ifPresent(v -> {
                guest.setName(v.get(NAME));
                guest.setAge(v.get(AGE));
            });
            assertThat(guest.getName()).isEqualTo("Bea");
            assertThat(guest.getAge()).isEqualTo(31);
        }

        @Test
        void aRecordIsBuiltFromTheValues() {
            Map<String, Object> sent = new HashMap<>(payload("title", "Relaunch", "seats", "50", "fee", "0",
                    "day", "2026-04-01", "start", "10:00", "opens", "2026-03-01T09:00", "published", false,
                    "room", "a", "tags", List.of("x", "y")));
            Event updated = EVENT_FORM.submitInto(submitted(sent), EVENT_FORM.stateOf(SAMPLE))
                    .map(v -> new Event(v.get(TITLE), v.get(SEATS), v.get(FEE), v.get(DAY), v.get(START), v.get(OPENS),
                            v.get(PUBLISHED), v.get(ROOM), v.get(TAGS)))
                    .orElseThrow();
            assertThat(updated).isEqualTo(new Event("Relaunch", 50, new BigDecimal("0"), LocalDate.of(2026, 4, 1),
                    LocalTime.of(10, 0), LocalDateTime.of(2026, 3, 1, 9, 0), false, "a", List.of("x", "y")));
        }

        @Test
        void aFieldOfAnotherFormIsNotInTheValues() {
            FormValues values = GUEST_FORM.submitInto(submitted(payload("name", "Ann")), new FormState()).orElseThrow();
            assertThatThrownBy(() -> values.get(TITLE)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
