package ai.mindconnect.ui.stateful.validation;

import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.stateful.FormField;
import ai.mindconnect.ui.stateful.FormValidator;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Path;
import jakarta.validation.Validator;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.metadata.BeanDescriptor;
import jakarta.validation.metadata.ConstraintDescriptor;
import jakarta.validation.metadata.PropertyDescriptor;

import java.lang.annotation.Annotation;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/** The constraints of one class, as a {@link FormValidator}; see {@link BeanValidation}. */
final class BeanValidator<T> implements FormValidator<T> {

    private final Validator validator;
    private final Class<T> type;
    private final Class<?>[] groups;
    private final BeanDescriptor descriptor;
    /** Names of the fields seen — checked against their property, and bound. */
    private final Set<String> boundNames = ConcurrentHashMap.newKeySet();

    BeanValidator(Validator validator, Class<T> type, Class<?>[] groups) {
        this.validator = validator;
        this.type = type;
        this.groups = groups;
        this.descriptor = validator.getConstraintsForClass(type);
    }

    /** Fails when {@code field} names a constrained property that cannot hold its value. */
    void checkField(FormField<T, ?> field) {
        if (boundNames.contains(field.name())) return;
        PropertyDescriptor property = descriptor.getConstraintsForProperty(field.name());
        if (property != null && !boxed(property.getElementClass()).isAssignableFrom(field.valueType())) {
            throw new IllegalArgumentException("field \"" + field.name() + "\" holds a " + field.valueType().getSimpleName()
                    + ", but " + type.getSimpleName() + "." + field.name() + " is a "
                    + property.getElementClass().getSimpleName());
        }
        boundNames.add(field.name());
    }

    @Override
    public String validateField(FormField<T, ?> field, Object value) {
        checkField(field);
        if (constraintsOf(field.name()).isEmpty()) return null;
        // An empty text field is null to the form's own rules; so it is to the constraints.
        Object checked = value instanceof String text && text.isEmpty() ? null : value;
        TreeSet<String> messages = new TreeSet<>();
        for (ConstraintViolation<T> violation : validator.validateValue(type, field.name(), checked, groups)) {
            messages.add(violation.getMessage());
        }
        return messages.isEmpty() ? null : String.join(", ", messages);
    }

    @Override
    public Map<String, String> validateObject(T object) {
        Map<String, TreeSet<String>> messages = new TreeMap<>();
        for (ConstraintViolation<T> violation : validator.validate(object, groups)) {
            String property = firstProperty(violation.getPropertyPath());
            if (checkedPerField(property, violation)) continue;
            messages.computeIfAbsent(property, p -> new TreeSet<>()).add(violation.getMessage());
        }
        Map<String, String> joined = new LinkedHashMap<>();
        messages.forEach((property, texts) -> joined.put(property, String.join(", ", texts)));
        return joined;
    }

    @Override
    public void customize(FormField<T, ?> field, UiField rendered) {
        checkField(field);
        boolean canBeNull = field.valueType() != Boolean.class && field.valueType() != List.class;
        boolean number = Number.class.isAssignableFrom(field.valueType());
        for (ConstraintDescriptor<?> constraint : constraintsOf(field.name())) {
            Annotation annotation = constraint.getAnnotation();
            if (annotation instanceof NotNull && canBeNull || annotation instanceof NotEmpty
                    || annotation instanceof NotBlank || annotation instanceof AssertTrue
                    || annotation instanceof Size size && size.min() >= 1) {
                rendered.setRequired(true);
            }
            if (!number) continue;
            if (annotation instanceof Min min && rendered.getMin() == null) rendered.setMin(String.valueOf(min.value()));
            if (annotation instanceof Max max && rendered.getMax() == null) rendered.setMax(String.valueOf(max.value()));
            if (annotation instanceof DecimalMin min && rendered.getMin() == null) rendered.setMin(min.value());
            if (annotation instanceof DecimalMax max && rendered.getMax() == null) rendered.setMax(max.value());
        }
    }

    @Override
    public String toString() {
        return "BeanValidation of " + type.getSimpleName();
    }

    private Set<ConstraintDescriptor<?>> constraintsOf(String property) {
        PropertyDescriptor described = descriptor.getConstraintsForProperty(property);
        return described == null ? Set.of()
                : described.findConstraints().unorderedAndMatchingGroups(groups).getConstraintDescriptors();
    }

    /** A violation of a bound field's own property constraint: already reported by {@link #validateField}. */
    private boolean checkedPerField(String property, ConstraintViolation<T> violation) {
        return !property.isEmpty() && boundNames.contains(property)
                && constraintsOf(property).contains(violation.getConstraintDescriptor());
    }

    /** The name of the first property on {@code path}; {@code ""} for the object itself. */
    private static String firstProperty(Path path) {
        Iterator<Path.Node> nodes = path.iterator();
        while (nodes.hasNext()) {
            Path.Node node = nodes.next();
            if (node.getName() != null && !node.getName().isEmpty()) return node.getName();
        }
        return "";
    }

    private static Class<?> boxed(Class<?> type) {
        if (!type.isPrimitive()) return type;
        if (type == int.class) return Integer.class;
        if (type == long.class) return Long.class;
        if (type == boolean.class) return Boolean.class;
        if (type == double.class) return Double.class;
        if (type == float.class) return Float.class;
        if (type == short.class) return Short.class;
        if (type == byte.class) return Byte.class;
        return Character.class;
    }
}
