---
title: "Components: wiring parent and child"
sidebar_position: 14
---

# Components: wiring parent and child

A **component** is a part of a page with its own listeners: an editor, a
card, a counter. You write it as a `SuiComponent<M>`, where `M` is the part
of the page's model it shows, and a view (or another component) mounts it.

This page explains how parent and child are connected. Each section covers
one idea. The example is one page, `/customers`, with:

- a **counter** mounted twice (`ClickCounter`);
- a **card per customer** (`CustomerCard`): a list of children;
- a **customer editor** in a dialog (`CustomerEditor`), whose model is the
  application's own `Customer` bean;
- inside the editor, a **tag picker** (`TagPicker`): a child of a child.

All of it is compiled and running code. The full classes are
[at the end](#the-whole-example).

## 1. The three wires

```mermaid
flowchart LR
  parent["Parent<br/>CustomersPage"]
  child["Child<br/>CustomerEditor"]
  parent -- "the model part goes down<br/>editor.of(model.editing)" --> child
  child -- "events go up<br/>saved.fire(customer)" --> parent
  ids["The model path is the id prefix<br/>save-action becomes editing.save-action"]
  child -.- ids
```

- **The model part goes down.** The parent mounts the child with a part of
  its own model: `editor.of(model.editing)`.
- **Events go up.** The child fires an `Event`; the parent listens to it
  once, in its constructor.
- **The model path is the id prefix.** The part sits at `editing` in the
  parent's model, so every id in the child starts with `editing.`. Two
  mounts never clash, and you never write a name for them.

That is all the wiring there is.

## 2. Components are fields

A component is an object made **with the view**, as a field:

```java
private final CustomerStore customers;
private final CustomerEditor editor = new CustomerEditor();
private final CustomerCard card = new CustomerCard();
private final ClickCounter counter = new ClickCounter();
```

The factory you register makes a new view for every request, so the
components are new for every request too. Between two clicks only the
page's **model** is kept, as JSON. A component therefore holds
collaborators (services, other components), never data. Everything it
shows lives in the part of the model it is mounted with.

A component that needs a service takes it in its constructor, and the view
hands it over from its own:

```java
public CustomersPage(CustomerStore customers) {
    this.customers = customers;
```

## 3. The model part goes down

The page has **one** model. The children's parts are fields in it:

```java
public static class Model {
    List<Customer> customers;
    Customer editing;
    ClickCounter.Model calls = new ClickCounter.Model("Calls");
    ClickCounter.Model mails = new ClickCounter.Model("Mails");
}
```

The child defines what its part looks like. For the counter that is its own
small class:

```java
public static class Model {
    String label;
    int count;
```

The parent mounts the child in `render` with `of(part)`. It renders the
component with that part and returns its tree:

```java
counter.of(model.calls),
counter.of(model.mails),
```

The child changes its part directly in its listeners. The part is an object
of the parent's model, so the change is in the page's model, and it is kept:

```java
on(UiAction.secondary("+1")).click(e -> {
    model.count++;
```

**`of(null)` renders nothing.** It returns `null`, and `UiStack.of(...)`
skips it. So "no editor open" is simply `model.editing == null`, and the
parent mounts the editor without an `if`:

```java
on(dialog("Edit customer", editor.of(model.editing))).close(e -> model.editing = null));
```

## 4. Events go up

A child tells its parent something by firing an **event**. It declares one
per thing it can say, as a field:

```java
final Event<Customer> saved = event();
final Event<Customer> cancelled = event();
```

It fires them from its own listeners:

```java
if (CUSTOMER_FORM.writeBeanIfValid(e, customer)) saved.fire(customer);
```

The parent listens **once, in its constructor**, where it made the child:

```java
on(editor.saved, (model, customer) -> {
    customers.save(customer);
    model.editing = null;
    model.customers = customers.findAll();
    toast(UiToast.success("Saved " + customer.getName() + "."));
});
on(editor.cancelled, (model, customer) -> model.editing = null);
```

The listener gets two things: the value the child fired, and the parent's
own **model of the mount that fired**. That is what makes one listener
enough for a component mounted twice: the counter fires `reachedTen`, and
the page listens once, whichever counter reached ten:

```java
on(counter.reachedTen, (model, count) -> toast("Ten contacts today."));
```

The event runs in the same request as the click, so what the parent's
listener changes (closing the dialog, reloading the list) is in the answer
to that click.

## 5. Ids: the model path is the prefix

Every id in a child's tree starts with the place of its part in the
parent's model, joined with `.`. The open `/customers` page has these ids:

| Node | Id |
|---|---|
| Calls counter | `calls` |
| Its *+1* button | `calls.plus-1-action` |
| Mails counter's *+1* | `mails.plus-1-action` |
| The editor | `editing` |
| Its form, its fields | `editing.form`, `editing.name`, `editing.email` |
| Its *Save* | `editing.save-action` |
| The tag picker's *VIP* | `editing.tags.vip-action` |
| The editor's dialog | `editing-dialog` |

Three rules make these:

- **A node with a listener and no id** gets one from its label and kind:
  *+1* becomes `plus-1-action`, *Save* becomes `save-action`. A second one
  with the same label gets `-2`.
- **A component's root without an id** gets the prefix itself (`calls`).
- **A form bound to the part itself** is `form`; a form bound to an object
  inside the part gets that object's path.

Rows, columns, list items and tree nodes keep their own ids. Every other
node without an id is numbered on the page (`calls~0` is the counter's
text), and an id used twice on one page is an error that names it.

A listener reads the form values under their **local** names. The editor's
form reads `name`, not `editing.name`, so the same `FormBinding` works in a
view and in a component.

## 6. Two mounts of one component

The counter is one object, mounted twice:

```java
counter.of(model.calls),
counter.of(model.mails),
```

Each mount has its own part (`calls`, `mails`) and so its own prefix. A
click on `mails.plus-1-action` runs the listener the counter bound in the
`mails` mount, with `model.mails` as its model. Nothing more is needed.

## 7. Children of children

A component mounts other components the same way a view does. The editor
holds the tag picker as a field:

```java
private final TagPicker tagPicker = new TagPicker();
```

and mounts it with a part of **its own** model, the customer's tag list:

```java
tagPicker.of(customer.getTags()));
```

The prefixes chain: the list sits at `tags` in the customer, the customer
at `editing` in the page, so the picker's button is
`editing.tags.vip-action`. The picker's model is the list itself:

```java
public class TagPicker extends SuiComponent<List<String>> {
```

A component may mount itself too, for a tree of parts; the path grows one
step per level, up to 8 steps.

## 8. Lists and maps of children

An object in a **list** gets its index, an object in a **map** its key. On
a score board with rounds in a list and teams in a map:

```java
List<ClickCounter.Model> rounds = new ArrayList<>();
Map<String, ClickCounter.Model> teams = new LinkedHashMap<>();
```

```java
for (ClickCounter.Model round : model.rounds) page.child(counter.of(round));
for (ClickCounter.Model team : model.teams.values()) page.child(counter.of(team));
```

the buttons are `rounds.0.plus-1-action`, `rounds.1.plus-1-action`,
`teams.red.plus-1-action` and `teams.blue.plus-1-action`.

**A list whose order changes** should not use the index: after a sort, the
index names another item, and the diff sees every card change. Name the
mount after the item's id instead:

```java
cards.child(card.of("customer-" + customer.getId(), customer));
```

The customer list is sorted by name, so the page does this: the cards are
`customer-c1`, `customer-c2`, and a renamed customer keeps its card's ids.

## 9. How the path is found

`of(part)` looks for `part` in the parent's model **by identity**: the very
object, not an equal one. It walks fields, list items, map values and array
items breadth-first. Some cases need care:

- **The shortest path wins.** An object held at `editing` and at
  `customers.0` is found at `editing`. A card mounted with `card.of(customer)`
  for that very object would get the prefix `editing` too, and its ids would
  clash with the editor's. The page avoids this twice: it loads a **copy**
  into `editing` (`customers.get(id)`), and it names the card mounts. Two
  places at the same depth are ambiguous, and `of(part)` refuses.
- **Values have no place.** A string, number, boolean, enum, date or UUID
  cannot be found by identity. Name the mount:

  ```java
  page.child(mottoBanner.of("motto", model.motto));
  ```

  Without the name, the mount fails with *MottoBanner.of(...) got the value
  "Play fair", which has no place of its own in ScoreBoardPage's model —
  name it: of("name", part)*.
- **An object that is not in the model**, or the parent's **whole** model,
  fails the same way. Keep the part in a field of the model, or name the
  mount.

`of("name", part)` takes letters, digits, `-` and `_` (and `.` between
steps). A value part is read-only for the child; to change it, the child
fires an event and the parent writes the field:

```java
on(UiAction.secondary("Shout")).click(e -> changed.fire(motto.toUpperCase())));
```

```java
on(mottoBanner.changed, (model, motto) -> model.motto = motto);
```

## 10. Your own objects as the model

A component's model need not be a class written for it. The editor shows
the application's `Customer` bean directly:

```java
public class CustomerEditor extends SuiComponent<Customer> {
```

The form binds the bean's getters and setters:

```java
static final FormField<Customer, String> NAME = FormField.text("name", "Name", Customer::getName, Customer::setName)
        .required().minLength(2);
```

```java
form(CUSTOMER_FORM, customer)
```

`writeBeanIfValid(e, customer)` writes valid input into the bean the model
holds. Invalid input is kept by the framework, keyed by the form's id, so
the field shows what the user typed, with its message, until it is fixed.
A listener that changes or replaces the bean drops the kept input, and so
does a valid submit.

## 11. Dialogs

A dialog shows a mounted component while its part is set:

```java
on(dialog("Edit customer", editor.of(model.editing))).close(e -> model.editing = null));
```

`dialog(title, content)` returns the dialog every time. It opens when the
content is not `null`, which is when `model.editing` is set. Its id comes
from the content: `editing-dialog` for the component mounted at `editing`.
The ×, the backdrop and Escape fire `close`, where the parent clears the
field. Opening the dialog is setting the field:

```java
on(card.editRequested, (model, customer) -> model.editing = customers.get(customer.getId()));
```

A valid *Save* answers with a `MERGE` of the changed card and a `REMOVE` of
`editing-dialog`.

## 12. A parent reads a child's form

A child need not have buttons of its own. An order page with two address
forms has one *Order* button, on the parent:

```java
return UiStack.of("order")
        .child(addressForm.of(model.billing))
        .child(addressForm.of(model.shipping))
        .child(on(UiAction.primary("Order")).payload("order").click(e -> {
            var billing = ADDRESS_FORM.writeRecordIfValid(e.child("billing"), null);
            billing.ifPresent(address -> model.billing.address = address);
            var shipping = ADDRESS_FORM.writeRecordIfValid(e.child("shipping"), null);
            shipping.ifPresent(address -> model.shipping.address = address);
```

`payload("order")` sends the values of everything inside `order`.
`e.child("billing")` is the event as the child mounted at `billing` sees
it: its fields under their local names, its kept input, its messages.
Nested children chain: `e.child("shipping").child("address")`.

Write each valid record into the model right away, as above, even when the
other form is invalid. A valid submit drops the kept input of its form, so a
form whose values are not written shows its old object again.

## 13. Events from children vs. topics from elsewhere

An `Event` is how a child tells its parent. A `Topic` is how the rest of the
application tells open pages: a save in another tab, a job, a message from
another system. Both are listened to the same way, once, in the
constructor:

```java
public static final Topic CUSTOMERS = Topic.of("customers");
```

```java
on(editor.saved, (model, customer) -> {
```

```java
on(CUSTOMERS, model -> model.customers = customers.findAll());
```

Whoever changes the customers says so with `views.publish(CustomersPage.CUSTOMERS)`,
from any thread. Every open page that listens to the topic runs its
listener and shows the difference.

| | `Event` | `Topic` |
|---|---|---|
| Between whom | A child and the part that mounts it, in one request | Any code in the application and every open page that listens |
| Carries data | Yes, the value fired (`saved.fire(customer)`) | No: it only says something changed; the listener loads it |
| When it runs | Right away, inside the child's listener that fired it | When the browser fetches after a push, and when the page is shown again |
| Where you react | `on(child.saved, (model, value) -> ...)` | `on(TOPIC, model -> ...)` |

A component can listen to a topic too. Its listener gets the component's own
part of the model:

```java
public class CustomerCount extends SuiComponent<CustomerCount.Model> {
```

```java
    public CustomerCount(CustomerStore customers) {
        on(CustomersPage.CUSTOMERS, count -> count.count = customers.findAll().size());
    }

    @Override
    protected UiNode render(Model count) {
        return UiText.of(count.count + " customers");
    }
```

The page that mounts it loads the first value, as for any part:

```java
on(UiAction.secondary("Show count")).click(e ->
        model.customers = new CustomerCount.Model(customers.findAll().size())),
customerCount.of(model.customers));
```

A page listens to its own topics and to those of the components its last
render mounted. While `model.customers` is `null` the counter is not mounted,
nobody on the page listens to `customers`, and a publish changes nothing
there. The click that mounts it answers with the whole page, so the browser
opens the page's push stream; from then on `customers` reaches it as a patch
(`MERGE customers "3 customers"`).

## 14. Common mistakes

| Mistake | What happens |
|---|---|
| `saved.fire(...)` in `render` | *an event fired while rendering: render shows the model, fire events from listeners* |
| Firing outside the component's own listeners | Refused: fire it from a listener the component bound |
| Listening to a child from a part that does not mount it | Refused when the event fires, naming the real parent |
| A value or the whole model in `of(part)` | Refused with the hint `of("name", part)` |
| One object at two places of the same depth | Refused: name the mount |
| Keeping data in a component field | Lost after the request: the component is made new with the view |
| Reading a child's form without `e.child(...)` | Refused; the error says to use `e.child(name)` |

## Checklist

For a component:

- [ ] `extends SuiComponent<M>`, where `M` is the part it shows: a small
      class of its own, or your bean.
- [ ] Collaborators in the constructor, data only in `M`.
- [ ] `final Event<T> x = event();` for each thing it tells its parent;
      `x.fire(value)` only in its listeners.
- [ ] `on(TOPIC, part -> ...)` in the constructor for what others change.

For the parent:

- [ ] The child as a `private final` field.
- [ ] Its part as a field of the model, created there or loaded by a
      listener.
- [ ] `on(child.x, (model, value) -> ...)` once, in the constructor.
- [ ] `child.of(model.part)` in `render`; `of("name", part)` for values
      and for lists that reorder.

## The whole example

```java
public class ClickCounter extends SuiComponent<ClickCounter.Model> {

    public static class Model {
        String label;
        int count;

        public Model() {
        }

        public Model(String label) {
            this.label = label;
        }
    }

    final Event<Integer> reachedTen = event();

    @Override
    protected UiNode render(Model model) {
        return UiStack.of(
                UiText.of(model.label + ": " + model.count),
                on(UiAction.secondary("+1")).click(e -> {
                    model.count++;
                    if (model.count == 10) reachedTen.fire(model.count);
                })).direction(UiStack.Direction.HORIZONTAL);
    }
}
```

```java
public class TagPicker extends SuiComponent<List<String>> {

    @Override
    protected UiNode render(List<String> tags) {
        return UiStack.of(
                UiText.of(tags.isEmpty() ? "No tags" : String.join(", ", tags)),
                on(UiAction.secondary("VIP")).click(e -> {
                    if (!tags.contains("vip")) tags.add("vip");
                })).direction(UiStack.Direction.HORIZONTAL);
    }
}
```

```java
public class CustomerEditor extends SuiComponent<Customer> {

    static final FormField<Customer, String> NAME = FormField.text("name", "Name", Customer::getName, Customer::setName)
            .required().minLength(2);
    static final FormField<Customer, String> EMAIL = FormField.text("email", "E-mail", Customer::getEmail, Customer::setEmail)
            .required();
    static final FormBinding<Customer> CUSTOMER_FORM = FormBinding.of(NAME, EMAIL);

    final Event<Customer> saved = event();
    final Event<Customer> cancelled = event();

    private final TagPicker tagPicker = new TagPicker();

    @Override
    protected UiNode render(Customer customer) {
        return UiStack.of(
                form(CUSTOMER_FORM, customer)
                        .action(on(UiAction.primary("Save")).click(e -> {
                            if (CUSTOMER_FORM.writeBeanIfValid(e, customer)) saved.fire(customer);
                        }))
                        .action(on(UiAction.secondary("Cancel")).click(e -> cancelled.fire(customer))),
                tagPicker.of(customer.getTags()));
    }
}
```

```java
public class CustomerCard extends SuiComponent<Customer> {

    final Event<Customer> editRequested = event();

    @Override
    protected UiNode render(Customer customer) {
        return UiStack.of(
                UiText.of(customer.getName() + " · " + customer.getEmail()),
                on(UiAction.secondary("Edit")).click(e -> editRequested.fire(customer)))
                .direction(UiStack.Direction.HORIZONTAL);
    }
}
```

```java
@SuiRoute("/customers")
public class CustomersPage extends SuiView<CustomersPage.Model> {

    public static final Topic CUSTOMERS = Topic.of("customers");

    public static class Model {
        List<Customer> customers;
        Customer editing;
        ClickCounter.Model calls = new ClickCounter.Model("Calls");
        ClickCounter.Model mails = new ClickCounter.Model("Mails");
    }

    private final CustomerStore customers;
    private final CustomerEditor editor = new CustomerEditor();
    private final CustomerCard card = new CustomerCard();
    private final ClickCounter counter = new ClickCounter();

    public CustomersPage(CustomerStore customers) {
        this.customers = customers;
        on(editor.saved, (model, customer) -> {
            customers.save(customer);
            model.editing = null;
            model.customers = customers.findAll();
            toast(UiToast.success("Saved " + customer.getName() + "."));
        });
        on(editor.cancelled, (model, customer) -> model.editing = null);
        on(card.editRequested, (model, customer) -> model.editing = customers.get(customer.getId()));
        on(counter.reachedTen, (model, count) -> toast("Ten contacts today."));
        on(CUSTOMERS, model -> model.customers = customers.findAll());
    }

    @Override
    protected Model initialModel(RouteParams params) {
        Model model = new Model();
        model.customers = customers.findAll();
        return model;
    }

    @Override
    protected UiNode render(Model model) {
        UiStack cards = UiStack.of("cards");
        for (Customer customer : model.customers) {
            cards.child(card.of("customer-" + customer.getId(), customer));
        }
        return UiStack.of(
                counter.of(model.calls),
                counter.of(model.mails),
                on(UiAction.primary("New customer")).click(e -> model.editing = new Customer()),
                cards,
                on(dialog("Edit customer", editor.of(model.editing))).close(e -> model.editing = null));
    }
}
```

`Customer` is a plain bean with `getId`, `getName`, `getEmail`, `getTags`
and setters; `CustomerStore` hands out copies. How the framework runs all
this, per request, is in [How stateful views work](./stateful-architecture.md#components).
