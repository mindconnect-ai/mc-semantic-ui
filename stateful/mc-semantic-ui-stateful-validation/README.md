# mc-semantic-ui-stateful-validation

> **Experimental.** The API, the wire format and the stored view state may
> change in any release.

Bean Validation (`jakarta.validation`) for the forms and editable tables of
[`mc-semantic-ui-stateful`](../mc-semantic-ui-stateful/README.md), modelled
on Vaadin's `BeanValidationBinder`. The constraints you already put on a bean
or a record check the bound fields; nothing is declared twice.

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-stateful-validation</artifactId>
</dependency>
<!-- a provider of your choice, e.g. -->
<dependency>
  <groupId>org.hibernate.validator</groupId>
  <artifactId>hibernate-validator</artifactId>
</dependency>
```

The module brings only `jakarta.validation-api`. Hibernate Validator's
default message interpolator needs an Expression Language implementation
(`org.glassfish.expressly:expressly`); without one, configure the
`ParameterMessageInterpolator`, which needs none:

```java
Validator validator = Validation.byDefaultProvider().configure()
        .messageInterpolator(new ParameterMessageInterpolator())
        .buildValidatorFactory().getValidator();

static final FormBinding<Supplier> SUPPLIER_FORM = BeanValidation.of(validator)
        .bind(Supplier.class, FormBinding.of(NAME, EMAIL, LEAD_DAYS));
static final TableBinding<Supplier> SUPPLIER_TABLE = BeanValidation.of(validator)
        .bind(Supplier.class, TableBinding.of(Supplier::getId, TableColumn.editable(NAME), TableColumn.editable(LEAD_DAYS)));
```

A field is matched to the property of the same name, on a bean (field or
getter) or a record (component).

| | |
|---|---|
| **Per field** | `Validator.validateValue(type, property, value)` on the converted value, after the field's own rules — in `submit` too, no object needed. An empty text field is checked as `null`, as the field's own rules treat it: `@Size`, `@Pattern`, `@Email` let it pass, `@NotNull`/`@NotEmpty`/`@NotBlank` do not. Several messages are joined by `", "`, sorted. |
| **Whole object** | `writeBeanIfValid` / `writeRecordIfValid` run `Validator.validate(object)` on the written bean or the built record. A violation goes to the field its property path starts with, a class-level one above the form; the bound properties' own constraints are not reported twice. A bean is set back when there are messages. |
| **Rendered** | `@NotNull`, `@NotEmpty`, `@NotBlank`, `@Size(min ≥ 1)`, `@AssertTrue` → required marker; `@Min`, `@Max`, `@DecimalMin`, `@DecimalMax` → a number field's `min`/`max`, unless the field sets its own. |
| **Declared** | `bind(type, form)` fails at once when a field's value type does not fit a constrained property (`String` field, `Integer` property). |

Order of checks: conversion → the field's rules (`required()`, `min(...)`,
`check(...)`) → property constraints → the binding's rules across fields
(`check(...)`) → class-level and cross-property constraints on the object.
Each step only sees what passed the one before, so a field the form already
calls "Required." gets no second message.

Groups: `BeanValidation.of(validator, Strict.class)`; the default group
otherwise.

**Limits.** Messages come in the validator's language — the stateful event
does not carry the request's locale; configure the validator's interpolator
for the locale you want. `@Size(max)` does not become a `maxlength`: the core
`UiField` has no such attribute. Class-level constraints need an object, so
they run on the write paths, not on a bare `submit`.
