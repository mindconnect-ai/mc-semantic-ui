package ai.mindconnect.ui.stateful.validation;

import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.stateful.FormBinding;
import ai.mindconnect.ui.stateful.FormBindingAccess;
import ai.mindconnect.ui.stateful.FormField;
import ai.mindconnect.ui.stateful.FormState;
import ai.mindconnect.ui.stateful.UiEvent;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;
import org.junit.jupiter.api.Test;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Bean Validation on a bound form: per field, the whole object, the rendered fields; a bean and a record. */
class BeanValidationTest {

    /** No Expression Language on the classpath: the parameter interpolator needs none. */
    static final Validator VALIDATOR = Validation.byDefaultProvider().configure()
            .messageInterpolator(new ParameterMessageInterpolator()).buildValidatorFactory().getValidator();

    /** A class-level constraint: the discount must not exceed the price; reported on "discount". */
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = DiscountBelowPrice.Check.class)
    public @interface DiscountBelowPrice {
        String message() default "Discount exceeds the price.";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};

        class Check implements ConstraintValidator<DiscountBelowPrice, Offer> {
            @Override
            public boolean isValid(Offer offer, ConstraintValidatorContext context) {
                if (offer.getPrice() == null || offer.getDiscount() == null) return true;
                if (offer.getDiscount().compareTo(offer.getPrice()) <= 0) return true;
                context.disableDefaultConstraintViolation();
                context.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
                        .addPropertyNode("discount").addConstraintViolation();
                return false;
            }
        }
    }

    /** A class-level constraint reported on the object itself. */
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = NotFree.Check.class)
    public @interface NotFree {
        String message() default "An offer is not free.";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};

        class Check implements ConstraintValidator<NotFree, Offer> {
            @Override
            public boolean isValid(Offer offer, ConstraintValidatorContext context) {
                return offer.getPrice() == null || offer.getPrice().signum() != 0
                        || offer.getDiscount() == null || offer.getDiscount().signum() != 0;
            }
        }
    }

    @DiscountBelowPrice
    @NotFree
    public static class Offer {
        @NotBlank
        @Size(max = 20)
        private String title;
        @Email
        private String contact;
        @NotNull
        @Min(1)
        @Max(99)
        private Integer quantity;
        @DecimalMax("10000")
        private BigDecimal price;
        private BigDecimal discount;

        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public String getContact() { return contact; }
        public void setContact(String contact) { this.contact = contact; }
        public Integer getQuantity() { return quantity; }
        public void setQuantity(Integer quantity) { this.quantity = quantity; }
        public BigDecimal getPrice() { return price; }
        public void setPrice(BigDecimal price) { this.price = price; }
        public BigDecimal getDiscount() { return discount; }
        public void setDiscount(BigDecimal discount) { this.discount = discount; }
    }

    static final FormField<Offer, String> TITLE = FormField.text("title", "Title", Offer::getTitle, Offer::setTitle);
    static final FormField<Offer, String> CONTACT = FormField.text("contact", "Contact", Offer::getContact, Offer::setContact);
    static final FormField<Offer, Integer> QUANTITY = FormField.integer("quantity", "Quantity", Offer::getQuantity, Offer::setQuantity);
    static final FormField<Offer, BigDecimal> PRICE = FormField.decimal("price", "Price", Offer::getPrice, Offer::setPrice);
    static final FormField<Offer, BigDecimal> DISCOUNT = FormField.decimal("discount", "Discount", Offer::getDiscount, Offer::setDiscount);

    static FormBinding<Offer> offerForm() {
        return BeanValidation.of(VALIDATOR).bind(Offer.class, FormBinding.of(TITLE, CONTACT, QUANTITY, PRICE, DISCOUNT));
    }

    private static UiEvent submitted(Object... nameValue) {
        Map<String, Object> payload = new LinkedHashMap<>();
        for (int i = 0; i < nameValue.length; i += 2) payload.put((String) nameValue[i], nameValue[i + 1]);
        return new UiEvent("save", "click", null, payload, List.of(), null);
    }

    @Test
    void propertyConstraintsBecomeFieldMessages_onTheOneWaySubmitToo() {
        var form = offerForm();
        var state = new FormState();

        assertThat(form.submit(submitted("title", "", "contact", "not-an-address", "quantity", "120", "price", "", "discount", ""), state))
                .isEmpty();
        assertThat(state.fieldError("title")).isEqualTo("must not be blank");
        assertThat(state.fieldError("contact")).isEqualTo("must be a well-formed email address");
        assertThat(state.fieldError("quantity")).isEqualTo("must be less than or equal to 99");
        assertThat(state.fieldError("price")).isNull();
    }

    @Test
    void anEmptyOptionalFieldPassesSizeAndEmail_butNotNotNull() {
        var state = new FormState();
        assertThat(offerForm().submit(submitted("title", "Ok", "contact", "", "quantity", "", "price", "", "discount", ""), state))
                .isEmpty();
        assertThat(state.fieldError("contact")).isNull();
        assertThat(state.fieldError("quantity")).isEqualTo("must not be null");
    }

    @Test
    void severalViolationsOnOneFieldAreJoined() {
        record Code(@Size(min = 3) @jakarta.validation.constraints.Pattern(regexp = "[a-z]*") String code) { }
        var form = BeanValidation.of(VALIDATOR).bind(Code.class,
                FormBinding.ofRecord(Code.class, FormField.text("code", "Code", Code::code)));
        var state = new FormState();

        assertThat(form.submit(submitted("code", "A"), state)).isEmpty();
        assertThat(state.fieldError("code")).isEqualTo("must match \"[a-z]*\", size must be between 3 and 2147483647");
    }

    @Test
    void theFieldsOwnRuleSpeaksFirst_noSecondMessageForRequired() {
        var title = FormField.text("title", "Title", Offer::getTitle, Offer::setTitle).required("Give it a title.");
        var form = BeanValidation.of(VALIDATOR).bind(Offer.class, FormBinding.of(title));
        var state = new FormState();

        form.submit(submitted("title", ""), state);
        assertThat(state.fieldError("title")).isEqualTo("Give it a title.");
    }

    @Test
    void classLevelConstraintsLandOnTheirPropertyOrAboveTheForm_andTheBeanIsSetBack() {
        var form = offerForm();
        var offer = new Offer();
        offer.setTitle("Old");
        var state = form.stateOf(offer);

        assertThat(form.writeBeanIfValid(submitted("title", "Chair", "contact", "", "quantity", "2", "price", "10", "discount", "12"),
                state, offer)).isFalse();
        assertThat(state.fieldError("discount")).isEqualTo("Discount exceeds the price.");
        assertThat(offer.getTitle()).isEqualTo("Old");
        assertThat(offer.getPrice()).isNull();

        assertThat(form.writeBeanIfValid(submitted("title", "Chair", "contact", "", "quantity", "2", "price", "0", "discount", "0"),
                state, offer)).isFalse();
        assertThat(state.formError()).isEqualTo("An offer is not free.");

        assertThat(form.writeBeanIfValid(submitted("title", "Chair", "contact", "", "quantity", "2", "price", "10", "discount", "2"),
                state, offer)).isTrue();
        assertThat(offer.getTitle()).isEqualTo("Chair");
        assertThat(state.hasErrors()).isFalse();
    }

    @Test
    void aBoundPropertysOwnConstraintIsNotReportedTwiceAtObjectLevel() {
        // Only the title is in the form; the bean's quantity is null and violates @NotNull: that one is reported, above the form.
        var form = BeanValidation.of(VALIDATOR).bind(Offer.class, FormBinding.of(TITLE));
        var offer = new Offer();
        var state = new FormState();

        assertThat(form.writeBeanIfValid(submitted("title", "Chair"), state, offer)).isFalse();
        assertThat(state.fieldError("title")).isNull();
        assertThat(state.formError()).isEqualTo("must not be null");
    }

    public record Ticket(@NotBlank String holder, @Min(1) @Max(8) int seats) { }

    @Test
    void aRecordIsCheckedPerFieldAndBuiltOnlyWhenValid() {
        var holder = FormField.text("holder", "Holder", Ticket::holder);
        var seats = FormField.integer("seats", "Seats", Ticket::seats).required();
        var form = BeanValidation.of(VALIDATOR).bind(Ticket.class, FormBinding.ofRecord(Ticket.class, holder, seats));
        var state = new FormState();

        assertThat(form.writeRecordIfValid(submitted("holder", "", "seats", "9"), state, null)).isEmpty();
        assertThat(state.fieldError("holder")).isEqualTo("must not be blank");
        assertThat(state.fieldError("seats")).isEqualTo("must be less than or equal to 8");

        assertThat(form.writeRecordIfValid(submitted("holder", "Ann", "seats", "2"), state, null)).contains(new Ticket("Ann", 2));
    }

    @Test
    void requiredMinAndMaxAreDerivedOntoTheRenderedField_theFieldsOwnBoundsWin() {
        var ownMin = FormField.integer("quantity", "Quantity", Offer::getQuantity).min(5);
        var form = BeanValidation.of(VALIDATOR).bind(Offer.class, FormBinding.of(TITLE, CONTACT, QUANTITY, PRICE));
        var own = BeanValidation.of(VALIDATOR).bind(Offer.class, FormBinding.of(ownMin));

        List<UiField> fields = FormBindingAccess.fields(form, form.stateOf(null));
        assertThat(fields.get(0).isRequired()).isTrue();
        assertThat(fields.get(1).isRequired()).isFalse();
        assertThat(fields.get(2).isRequired()).isTrue();
        assertThat(fields.get(2).getMin()).isEqualTo("1");
        assertThat(fields.get(2).getMax()).isEqualTo("99");
        assertThat(fields.get(3).getMax()).isEqualTo("10000");
        assertThat(FormBindingAccess.fields(own, own.stateOf(null)).get(0).getMin()).isEqualTo("5");
    }

    @Test
    void aFieldWhosePropertyCannotHoldItsValueFailsWhenBound() {
        var wrong = FormField.text("quantity", "Quantity", (Offer o) -> String.valueOf(o.getQuantity()));
        assertThatThrownBy(() -> BeanValidation.of(VALIDATOR).bind(Offer.class, FormBinding.of(wrong)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("\"quantity\" holds a String, but Offer.quantity is a Integer");
    }

    interface Strict { }

    public static class Grouped {
        @NotBlank(groups = Strict.class)
        private String name;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
    }

    @Test
    void groupsSelectTheConstraints() {
        var name = FormField.text("name", "Name", Grouped::getName, Grouped::setName);
        var lenient = BeanValidation.of(VALIDATOR).bind(Grouped.class, FormBinding.of(name));
        var strict = BeanValidation.of(VALIDATOR, Strict.class).bind(Grouped.class, FormBinding.of(name));

        assertThat(lenient.submit(submitted("name", ""), new FormState())).isPresent();
        assertThat(strict.submit(submitted("name", ""), new FormState())).isEmpty();
        assertThat(FormBindingAccess.fields(strict, new FormState()).get(0).isRequired()).isTrue();
    }

    @Test
    void noExpressionLanguageIsOnTheTestClasspath() {
        assertThatThrownBy(() -> Class.forName("jakarta.el.ExpressionFactory")).isInstanceOf(ClassNotFoundException.class);
    }
}
