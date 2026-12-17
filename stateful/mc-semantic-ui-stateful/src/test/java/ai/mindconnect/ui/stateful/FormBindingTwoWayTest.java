package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiField;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Writing a form's values back: into a bean through setters, into a new record — through the public API, without the engine. */
class FormBindingTwoWayTest {

    /** A bean with one property per kind. */
    static class Booking {
        String title;
        String notes;
        String secret;
        String html;
        String version;
        Integer seats;
        BigDecimal fee;
        BigDecimal price;
        BigDecimal discount;
        Boolean confirmed;
        LocalDate day;
        LocalTime start;
        LocalDateTime opens;
        String room;
        List<String> tags;
    }

    static final List<UiField.Option> ROOMS = List.of(UiField.Option.of("a", "A"), UiField.Option.of("b", "B"));
    static final List<UiField.Option> TAGS = List.of(UiField.Option.of("x", "X"), UiField.Option.of("y", "Y"));

    static final FormBinding<Booking> BOOKING_FORM = FormBinding.of(
            FormField.text("title", "Title", (Booking b) -> b.title, (b, v) -> b.title = v).required(),
            FormField.textarea("notes", "Notes", (Booking b) -> b.notes, (b, v) -> b.notes = v),
            FormField.password("secret", "Secret", (Booking b) -> b.secret, (b, v) -> b.secret = v),
            FormField.richtext("html", "Html", (Booking b) -> b.html, (b, v) -> b.html = v),
            FormField.hidden("version", (Booking b) -> b.version, (b, v) -> b.version = v),
            FormField.integer("seats", "Seats", (Booking b) -> b.seats, (b, v) -> b.seats = v).min(1),
            FormField.decimal("fee", "Fee", (Booking b) -> b.fee, (b, v) -> b.fee = v),
            FormField.currency("price", "Price", (Booking b) -> b.price, (b, v) -> b.price = v),
            FormField.percent("discount", "Discount", (Booking b) -> b.discount, (b, v) -> b.discount = v),
            FormField.bool("confirmed", "Confirmed", (Booking b) -> b.confirmed, (b, v) -> b.confirmed = v),
            FormField.date("day", "Day", (Booking b) -> b.day, (b, v) -> b.day = v),
            FormField.time("start", "Start", (Booking b) -> b.start, (b, v) -> b.start = v),
            FormField.dateTime("opens", "Opens", (Booking b) -> b.opens, (b, v) -> b.opens = v),
            FormField.select("room", "Room", (Booking b) -> b.room, (b, v) -> b.room = v, ROOMS),
            FormField.multiselect("tags", "Tags", (Booking b) -> b.tags, (b, v) -> b.tags = v, TAGS));

    private static UiEvent submitted(Map<String, Object> payload) {
        return new UiEvent("save", "click", null, payload, List.of(), null);
    }

    private static Map<String, Object> payload(Object... nameValue) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < nameValue.length; i += 2) map.put((String) nameValue[i], nameValue[i + 1]);
        return map;
    }

    private static Map<String, Object> validBooking() {
        return payload("title", " Launch ", "notes", "two\nlines", "secret", "s3cr3t", "html", "<b>x</b>",
                "version", "7", "seats", "40", "fee", "12.50", "price", "99", "discount", "5.5", "confirmed", true,
                "day", "2026-03-01", "start", "09:30", "opens", "2026-02-01T08:00", "room", "b", "tags", List.of("y", "x"));
    }

    @Test
    void writeBeanIfValidWritesEveryKindThroughItsSetter_andTheFormShowsWhatTheBeanNowHolds() {
        var booking = new Booking();
        var form = new OneForm<>(BOOKING_FORM);
        var event = form.event(validBooking());

        assertThat(BOOKING_FORM.writeBeanIfValid(event, booking)).isTrue();

        assertThat(booking.title).isEqualTo("Launch");
        assertThat(booking.notes).isEqualTo("two\nlines");
        assertThat(booking.secret).isEqualTo("s3cr3t");
        assertThat(booking.html).isEqualTo("<b>x</b>");
        assertThat(booking.version).isEqualTo("7");
        assertThat(booking.seats).isEqualTo(40);
        assertThat(booking.fee).isEqualByComparingTo("12.50");
        assertThat(booking.price).isEqualByComparingTo("99");
        assertThat(booking.discount).isEqualByComparingTo("5.5");
        assertThat(booking.confirmed).isTrue();
        assertThat(booking.day).isEqualTo(LocalDate.of(2026, 3, 1));
        assertThat(booking.start).isEqualTo(LocalTime.of(9, 30));
        assertThat(booking.opens).isEqualTo(LocalDateTime.of(2026, 2, 1, 8, 0));
        assertThat(booking.room).isEqualTo("b");
        assertThat(booking.tags).containsExactly("y", "x");
        // Nothing is kept: the form shows the bean, " Launch " as "Launch".
        assertThat(form.kept()).isNull();
        assertThat(BOOKING_FORM.hasChanges(event, booking)).isFalse();
    }

    @Test
    void writeBeanIfValidLeavesTheBeanUntouchedOnAnyMessage_andKeepsTheInputAsSent() {
        var booking = new Booking();
        booking.title = "Old";
        booking.seats = 3;
        var form = new OneForm<>(BOOKING_FORM);

        var oneBad = validBooking();
        oneBad.put("seats", "0");
        assertThat(BOOKING_FORM.writeBeanIfValid(form.event(oneBad), booking)).isFalse();
        var state = form.kept();

        assertThat(booking.title).isEqualTo("Old");
        assertThat(booking.seats).isEqualTo(3);
        assertThat(booking.fee).isNull();
        assertThat(state.fieldError("seats")).isEqualTo("Must be at least 1.");
        assertThat(state.input("title")).isEqualTo(" Launch ");
        assertThat(state.input("seats")).isEqualTo("0");
    }

    @Test
    void aCrossFieldRuleThatFailsWritesNothingEither() {
        class Bean {
            Integer from = 1;
            Integer to = 2;
        }
        var from = FormField.integer("from", "From", (Bean b) -> b.from, (b, v) -> b.from = v);
        var to = FormField.integer("to", "To", (Bean b) -> b.to, (b, v) -> b.to = v);
        var form = FormBinding.of(from, to).check(to, v -> v.get(to) >= v.get(from), "Must not be before From.");
        var bean = new Bean();

        assertThat(form.writeBeanIfValid(new OneForm<>(form).event(payload("from", "5", "to", "4")), bean)).isFalse();
        assertThat(bean.from).isEqualTo(1);
        assertThat(bean.to).isEqualTo(2);
    }

    @Test
    void aFieldWithoutASetterIsReadOnlyForTheBean() {
        class Bean {
            String id = "b-1";
            String name;
        }
        var form = FormBinding.of(FormField.hidden("id", (Bean b) -> b.id),
                FormField.text("name", "Name", (Bean b) -> b.name, (b, v) -> b.name = v));
        var bean = new Bean();

        assertThat(form.writeBeanIfValid(new OneForm<>(form).event(payload("id", "forged", "name", "Ann")), bean)).isTrue();
        assertThat(bean.id).isEqualTo("b-1");
        assertThat(bean.name).isEqualTo("Ann");
    }

    @Test
    void writeBeanWritesOnlyTheFieldsTheValuesHave() {
        var name = FormField.text("title", "Title", (Booking b) -> b.title, (b, v) -> b.title = v);
        var seats = FormField.integer("seats", "Seats", (Booking b) -> b.seats, (b, v) -> b.seats = v);
        var rowValues = FormBinding.of(seats).submitInto(submitted(payload("seats", "9")), new FormState()).orElseThrow();
        var booking = new Booking();
        booking.title = "Kept";

        FormBinding.of(name, seats).writeBean(rowValues, booking);

        assertThat(booking.title).isEqualTo("Kept");
        assertThat(booking.seats).isEqualTo(9);
    }

    @Test
    void hasChangesComparesValuesNotSpelling() {
        var booking = new Booking();
        booking.title = "Launch";
        booking.fee = new BigDecimal("12.50");
        var form = new OneForm<>(BOOKING_FORM);
        assertThat(BOOKING_FORM.hasChanges(form.event(payload()), booking)).isFalse();
        assertThat(BOOKING_FORM.hasChanges(form.event(payload("fee", "12.5", "title", " Launch ")), booking)).isFalse();
        assertThat(BOOKING_FORM.hasChanges(form.event(payload("fee", "abc")), booking)).isTrue();
        assertThat(BOOKING_FORM.hasChanges(form.event(payload("fee", "12.50", "seats", "3")), booking)).isTrue();

        // Input the form keeps counts for a field the event does not send.
        BOOKING_FORM.writeBeanIfValid(form.event(payload("title", "Launch", "seats", "x")), booking);
        assertThat(BOOKING_FORM.hasChanges(form.event(payload("title", "Launch")), booking)).isTrue();
    }

    // ── records ────────────────────────────────────────────────────────────

    public record Product(String id, String sku, String name, int stock, BigDecimal price, boolean active, List<String> tags) { }

    static final FormField<Product, String> SKU = FormField.text("sku", "SKU", Product::sku).required();
    static final FormField<Product, String> NAME = FormField.text("name", "Name", Product::name);
    static final FormField<Product, Integer> STOCK = FormField.integer("stock", "Stock", Product::stock).required();
    static final FormField<Product, BigDecimal> PRICE = FormField.decimal("price", "Price", Product::price);
    static final FormField<Product, Boolean> ACTIVE = FormField.bool("active", "Active", Product::active);
    static final FormBinding<Product> PRODUCT_FORM = FormBinding.ofRecord(Product.class, SKU, NAME, STOCK, PRICE, ACTIVE);

    private static final Product EXISTING = new Product("p-1", "A-1", "Old", 3, new BigDecimal("1.00"), false, List.of("x"));

    @Test
    void writeRecordIfValidCopiesTheExistingRecordWithTheFormsValues() {
        var form = new OneForm<>(PRODUCT_FORM);

        Optional<Product> written = PRODUCT_FORM.writeRecordIfValid(
                form.event(payload("sku", "B-2", "name", " New ", "stock", "8", "price", "2.5", "active", true)), EXISTING);

        assertThat(written).contains(new Product("p-1", "B-2", "New", 8, new BigDecimal("2.5"), true, List.of("x")));
        assertThat(form.kept()).isNull();
    }

    @Test
    void withoutAnExistingRecordUnboundComponentsAreNullZeroOrFalse() {
        var values = PRODUCT_FORM.submit(submitted(payload("sku", "B-2", "name", "", "stock", "8", "price", "")))
                .orElseThrow();

        assertThat(PRODUCT_FORM.writeRecord(values)).isEqualTo(new Product(null, "B-2", "", 8, null, false, null));
    }

    @Test
    void writeRecordIfValidIsEmptyOnAnyMessage() {
        var form = new OneForm<>(PRODUCT_FORM);

        assertThat(PRODUCT_FORM.writeRecordIfValid(form.event(payload("sku", "", "stock", "x")), EXISTING)).isEmpty();
        var state = form.kept();
        assertThat(state.fieldError("sku")).isEqualTo("Required.");
        assertThat(state.fieldError("stock")).isEqualTo("Enter a whole number.");
    }

    @Test
    void aRecordBindingIsCheckedWhenItIsDeclared() {
        assertThatThrownBy(() -> FormBinding.ofRecord(Product.class, FormField.text("title", "Title", Product::name)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("\"title\" names no component of Product");
        assertThatThrownBy(() -> FormBinding.ofRecord(Product.class, FormField.text("price", "Price", Product::name)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("holds a String, but Product.price is a BigDecimal");
        assertThatThrownBy(() -> FormBinding.ofRecord(Product.class, FormField.integer("stock", "Stock", Product::stock)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("can be left empty, but Product.stock is a int");
    }

    @Test
    void writeRecordNeedsARecordBinding() {
        var values = FormBinding.of(SKU).submit(submitted(payload("sku", "A"))).orElseThrow();
        assertThatThrownBy(() -> FormBinding.of(SKU).writeRecord(values))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("FormBinding.ofRecord");
    }

    @Test
    void theRecordsOwnCheckSpeaksForItself() {
        record Positive(Integer amount) {
            Positive {
                if (amount != null && amount < 0) throw new IllegalArgumentException("negative");
            }
        }
        var form = FormBinding.ofRecord(Positive.class, FormField.integer("amount", "Amount", Positive::amount));
        var values = form.submit(submitted(payload("amount", "-1"))).orElseThrow();
        assertThatThrownBy(() -> form.writeRecord(values)).isInstanceOf(IllegalArgumentException.class).hasMessage("negative");
    }
}
