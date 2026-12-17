package ai.mindconnect.ui.stateful.validation;

import ai.mindconnect.ui.stateful.FormBinding;
import ai.mindconnect.ui.stateful.FormValidator;
import ai.mindconnect.ui.stateful.TableBinding;
import jakarta.validation.Validator;
import jakarta.validation.groups.Default;

import java.util.Objects;

/**
 * Bean Validation for the stateful forms and editable tables, like Vaadin's
 * {@code BeanValidationBinder}: the constraints on the bound class's
 * properties check the fields of the same name, class-level and
 * cross-property constraints check the whole object once it is written, and
 * the rendered fields show what the constraints demand.
 *
 * <pre>{@code
 * static final FormBinding<Customer> CUSTOMER_FORM =
 *         BeanValidation.of(validator).bind(Customer.class, FormBinding.of(NAME, EMAIL, AGE));
 * }</pre>
 *
 * <ul>
 *   <li><b>Per field</b> — a field named like a property is checked with
 *       {@code Validator.validateValue(type, property, value)} on its
 *       converted value, after its own rules; no object is needed, so this
 *       works with {@link FormBinding#submit} as well. An empty text field is
 *       checked as {@code null}, the way the field's own rules treat it:
 *       {@code @Size}, {@code @Pattern} and {@code @Email} let it pass,
 *       {@code @NotNull}, {@code @NotEmpty} and {@code @NotBlank} do not.
 *       Several messages on one field are joined by {@code ", "}, sorted.</li>
 *   <li><b>Whole object</b> — {@code writeBeanIfValid} and
 *       {@code writeRecordIfValid} run {@code Validator.validate(object)} on
 *       the written bean or built record; a violation goes to the field its
 *       property path starts with, any other — class-level — above the form.
 *       The property constraints of bound fields were checked per field and
 *       are not reported twice. A bean is set back when there are messages.</li>
 *   <li><b>Rendered</b> — {@code @NotNull}, {@code @NotEmpty},
 *       {@code @NotBlank}, {@code @Size(min ≥ 1)} and {@code @AssertTrue}
 *       mark a field required; {@code @Min}, {@code @Max},
 *       {@code @DecimalMin} and {@code @DecimalMax} become a number field's
 *       {@code min} and {@code max}, unless the field sets its own.</li>
 * </ul>
 *
 * <p>Messages come in the validator's own language: the stateful event does
 * not carry the request's locale. Configure the {@link Validator} — its
 * message interpolator — for the locale you want.
 */
public final class BeanValidation {

    private final Validator validator;
    private final Class<?>[] groups;

    private BeanValidation(Validator validator, Class<?>[] groups) {
        this.validator = validator;
        this.groups = groups;
    }

    /**
     * Validation with {@code validator}, for the {@code groups} given — the
     * default group when there are none.
     */
    public static BeanValidation of(Validator validator, Class<?>... groups) {
        Objects.requireNonNull(validator, "validator");
        return new BeanValidation(validator, groups == null || groups.length == 0 ? new Class<?>[] {Default.class}
                : groups.clone());
    }

    /**
     * Attaches the constraints of {@code type} to {@code binding} and returns
     * it. Every field named like a constrained property is checked here: a
     * field whose value type the property cannot hold fails now, not at the
     * first submit.
     */
    public <T> FormBinding<T> bind(Class<T> type, FormBinding<T> binding) {
        BeanValidator<T> beanValidator = new BeanValidator<>(validator, type, groups);
        binding.fields().forEach(beanValidator::checkField);
        return binding.validateWith(beanValidator);
    }

    /** {@link #bind(Class, FormBinding)} for the editable columns of a table; a field is checked when it is first rendered. */
    public <T> TableBinding<T> bind(Class<T> type, TableBinding<T> table) {
        return table.validateWith(validatorFor(type));
    }

    /** The constraints of {@code type} as a {@link FormValidator}, to attach yourself. */
    public <T> FormValidator<T> validatorFor(Class<T> type) {
        return new BeanValidator<>(validator, type, groups);
    }
}
