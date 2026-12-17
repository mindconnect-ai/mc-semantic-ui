---
title: "Components: wiring parent and child"
sidebar_position: 14
---

# Components: wiring parent and child

:::warning Experimental

Stateful views are new and experimental. The API, the wire format and the
stored view state may change in any release, without a migration path. Try
them, and expect to adapt your code when you upgrade.

:::

A **component** is a part of a page with its own listeners: an editor, a
card, a counter. You write it as a `SuiComponent<M>`, where `M` is the part
of the page's model it shows, and a view (or another component) mounts it.

This page explains how parent and child are connected. Each section covers
one idea. The example is one page, `/customers`, with:

- a **counter** mounted twice (`ClickCounter`);
- a **card per customer** (`CustomerCard`): a list of children;
- a **customer editor** in a dialog (`CustomerEditComponent`), whose model is the
  application's own `Customer` bean;
- inside the editor, a **tag picker** (`TagPicker`): a child of a child.

All of it is compiled and running code. The full classes are
[at the end](#the-whole-example).

## 1. The three wires

```mermaid
flowchart LR
  parent["Parent<br/>CustomersPage"]
  child["Child<br/>CustomerEditComponent"]
  parent -- "the model part goes down<br/>counter.of(model.calls), openDialog(editor, customer)" --> child
  child -- "events go up<br/>saved.fire(customer)" --> parent
  ids["The model path or dialog name is the id prefix<br/>save-action becomes customer-edit.save-action"]
  child -.- ids
```

- **The model part goes down.** The parent mounts the child with a part of
  its own model, `counter.of(model.calls)`, or opens it in a dialog with
  the object to edit, `openDialog(editor, customer)`.
- **Events go up.** The child fires an `Event`; the parent listens to it in
  `render`, right where it creates the child.
- **The model path or dialog name is the id prefix.** The calls counter sits
  at `calls`, so its ids start with `calls.`; the editor's dialog is called
  `customer-edit`, so its ids start with `customer-edit.`. Two mounts never
  clash, and you rarely write a name for them.

That is all the wiring there is. The rule behind it: **`render` declares
everything that reacts; listeners change the model.**

## 2. Components are created in render

A component is created in `render`, where it is used, and its events are
listened to right next to it:

```java
var editor = new CustomerEditComponent();
on(editor.saved, customer -> {
    customers.save(customer);
    closeDialog(editor);
    model.customers = customers.findAll();
    toast(UiToast.success("Saved " + customer.getName() + "."));
});
on(editor.cancelled, customer -> closeDialog(editor));
```

Between two clicks only the page's **model** is kept, as JSON. The view and
its components are made new for every request, so a component holds
collaborators (services, other components), never data. Everything it shows
lives in the part of the model it is mounted with. Creating it in each
render is cheap for the same reason: it holds nothing worth keeping.

A component that needs a service takes it in its constructor, and the view
hands over its own:

```java
var customerCount = new CustomerCount(customers);
```

The view itself keeps only its collaborators:

```java
public CustomersPage(CustomerStore customers) {
    this.customers = customers;
}
```

## 3. The model part goes down

The page has **one** model. The children's parts are fields in it:

```java
public static class Model {
    List<Customer> customers;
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
skips it, so a part that is not loaded yet needs no `if`.

The customer editor gets its part differently: it is not in the page's
model at all. A dialog keeps its own model, see [Dialogs](#11-dialogs).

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

The parent listens in `render`, where it created the child (the block in
[section 2](#2-components-are-created-in-render)). The listener gets the
value the child fired, and it closes over `model` like any other listener
in `render`. One listener is enough for a component mounted twice: the
counter fires `reachedTen`, and the page listens once, whichever counter
reached ten:

```java
var counter = new ClickCounter();
on(counter.reachedTen, count -> toast("Ten contacts today."));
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
| The editor's dialog | `customer-edit-dialog` |
| The editor | `customer-edit` |
| Its form, its fields | `customer-edit.form`, `customer-edit.name`, `customer-edit.email` |
| Its *Save* | `customer-edit.save-action` |
| The tag picker's *VIP* | `customer-edit.tags.vip-action` |

The editor's ids exist while its dialog is open; they are the same each
time it opens. Three rules make these:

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
form reads `name`, not `customer-edit.name`, so the same `FormBinding` works in a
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
creates the tag picker in its own `render`:

```java
var tagPicker = new TagPicker();
```

and mounts it with a part of **its own** model, the customer's tag list:

```java
tagPicker.of(customer.getTags()));
```

The prefixes chain: the list sits at `tags` in the customer, the customer
in the dialog `customer-edit`, so the picker's button is
`customer-edit.tags.vip-action`. The picker's model is the list itself:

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

- **The shortest path wins.** An object held at `current` and at
  `customers.0` is found at `current`, so two mounts of it get the same
  prefix and their ids clash. Two places at the same depth are ambiguous,
  and `of(part)` refuses. In both cases, name the mounts.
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
on(mottoBanner.changed, motto -> model.motto = motto);
```

## 10. Your own objects as the model

A component's model need not be a class written for it. The editor shows
the application's `Customer` bean directly:

```java
public class CustomerEditComponent extends SuiComponent<Customer> {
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

A dialog is **declared** in `render` and **opened** by a listener. The
declaration shows nothing; it says which dialog the page has:

```java
dialog("Edit customer", editor));
```

A listener opens it with the object to edit, like Vaadin's
`dialog.open()`:

```java
on(card.editRequested, customer -> openDialog(editor, customers.get(customer.getId())));
```

```java
on(UiAction.primary("New customer")).click(e -> openDialog(editor, new Customer())),
```

and closes it again, here from the editor's own events:

```java
on(editor.cancelled, customer -> closeDialog(editor));
```

The ×, the backdrop and Escape close it by themselves. A listener of your
own, `on(dialog(...)).close(e -> ...)`, runs first if you need one.

- **The dialog keeps its own model.** The customer passed to `openDialog`
  is not a field of the page's model; it is stored next to it, under the
  dialog's name, as the editor's `M`. A reload shows the open dialog with
  that customer and with what was typed.
- **The name comes from the component's class**, never from the title:
  `CustomerEditComponent` is `customer-edit`, the dialog is
  `customer-edit-dialog`, everything in it starts with `customer-edit.`.
  Two dialogs showing one component class need a name of their own:
  `dialog("other", "Edit customer", other)`.
- **The title may depend on the dialog's model**:
  `dialog(customer -> customer.id() == null ? "New customer" : "Edit customer", editor)`.
  It is made at every render; a title that changes while the dialog is open
  reaches the browser as a `MERGE` on the dialog.
- **Only declared dialogs open.** `openDialog` for a dialog the last render
  did not declare fails at once. A dialog that a render no longer declares
  is closed. Opening an open dialog replaces its model; closing a closed one
  changes nothing.
- **A dialog without a component** needs no model: declare it with
  `UiDialog notice = dialog("Notice", UiText.of("..."));` and open it with
  `openDialog(notice)`. A button inside it closes it with `closeDialog()`,
  which closes the dialog that holds the clicked control.

Clicking *Edit* answers with an `APPEND` of `customer-edit-dialog`. A
valid *Save* answers with a `MERGE` of the changed card and a `REMOVE` of
the dialog. A second close of a closed dialog answers with an empty patch.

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
another system. Both are listened to the same way, in `render`:

```java
public static final Topic CUSTOMERS = Topic.of("customers");
```

```java
on(editor.saved, customer -> {
```

```java
on(CUSTOMERS, () -> model.customers = customers.findAll());
```

Whoever changes the customers says so with `views.publish(CustomersPage.CUSTOMERS)`,
from any thread. Every open page that listens to the topic runs its
listener and shows the difference.

| | `Event` | `Topic` |
|---|---|---|
| Between whom | A child and the part that creates it, in one request | Any code in the application and every open page that listens |
| Carries data | Yes, the value fired (`saved.fire(customer)`) | No: it only says something changed; the listener loads it |
| When it runs | Right away, inside the child's listener that fired it | When the browser fetches after a push, and when the page is shown again |
| Where you react | `on(child.saved, value -> ...)` in `render` | `on(TOPIC, () -> ...)` in `render` |

A component can listen to a topic too, in its own `render`, with its own
part of the model:

```java
public class CustomerCount extends SuiComponent<CustomerCount.Model> {
```

```java
    @Override
    protected UiNode render(Model count) {
        on(CustomersPage.CUSTOMERS, () -> count.count = customers.findAll().size());
        return UiText.of(count.count + " customers");
    }
```

The page that mounts it loads the first value, as for any part:

```java
on(UiAction.secondary("Show count")).click(e ->
        model.customers = new CustomerCount.Model(customers.findAll().size())),
customerCount.of(model.customers));
```

A page listens to the topics its last render listened to, its own and those
of the components it mounted. While `model.customers` is `null` the counter
is not rendered, nobody on the page listens to `customers`, and a publish
changes nothing there. The click that mounts it answers with the whole page,
so the browser opens the page's push stream; from then on `customers`
reaches it as a patch (`MERGE customers "3 customers"`).

## 14. Common mistakes

| Mistake | What happens |
|---|---|
| `saved.fire(...)` in `render` | *an event fired while rendering: render shows the model, fire events from listeners* |
| Firing outside the component's own listeners | Refused: fire it from a listener the component bound |
| Listening to a child from a part that does not mount it | Refused when the event fires, naming the real parent |
| A value or the whole model in `of(part)` | Refused with the hint `of("name", part)` |
| One object at two places of the same depth | Refused: name the mount |
| Keeping data in a component field | Lost after the request: the component is made new in every render |
| `openDialog` for a dialog `render` does not declare | Refused at once: *not declared by the page's last render* |
| Reading a child's form without `e.child(...)` | Refused; the error says to use `e.child(name)` |

## Checklist

For a component:

- [ ] `extends SuiComponent<M>`, where `M` is the part it shows: a small
      class of its own, or your bean.
- [ ] Collaborators in the constructor, data only in `M`.
- [ ] `final Event<T> x = event();` for each thing it tells its parent;
      `x.fire(value)` only in its listeners.
- [ ] `on(TOPIC, () -> ...)` in `render` for what others change.

For the parent:

- [ ] `var child = new Child(...)` in `render`, `on(child.x, value -> ...)`
      next to it.
- [ ] Its part as a field of the model, created there or loaded by a
      listener; `child.of(model.part)` in `render`; `of("name", part)` for
      values and for lists that reorder.
- [ ] Or a dialog: `dialog("Title", child)` in `render`,
      `openDialog(child, object)` and `closeDialog(child)` in listeners.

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
public class CustomerEditComponent extends SuiComponent<Customer> {

    static final FormField<Customer, String> NAME = FormField.text("name", "Name", Customer::getName, Customer::setName)
            .required().minLength(2);
    static final FormField<Customer, String> EMAIL = FormField.text("email", "E-mail", Customer::getEmail, Customer::setEmail)
            .required();
    static final FormBinding<Customer> CUSTOMER_FORM = FormBinding.of(NAME, EMAIL);

    final Event<Customer> saved = event();
    final Event<Customer> cancelled = event();

    @Override
    protected UiNode render(Customer customer) {
        var tagPicker = new TagPicker();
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
        ClickCounter.Model calls = new ClickCounter.Model("Calls");
        ClickCounter.Model mails = new ClickCounter.Model("Mails");
    }

    private final CustomerStore customers;

    public CustomersPage(CustomerStore customers) {
        this.customers = customers;
    }

    @Override
    protected Model initialModel(RouteParams params) {
        Model model = new Model();
        model.customers = customers.findAll();
        return model;
    }

    @Override
    protected UiNode render(Model model) {
        on(CUSTOMERS, () -> model.customers = customers.findAll());

        var editor = new CustomerEditComponent();
        on(editor.saved, customer -> {
            customers.save(customer);
            closeDialog(editor);
            model.customers = customers.findAll();
            toast(UiToast.success("Saved " + customer.getName() + "."));
        });
        on(editor.cancelled, customer -> closeDialog(editor));

        var card = new CustomerCard();
        on(card.editRequested, customer -> openDialog(editor, customers.get(customer.getId())));

        var counter = new ClickCounter();
        on(counter.reachedTen, count -> toast("Ten contacts today."));

        UiStack cards = UiStack.of("cards");
        for (Customer customer : model.customers) {
            cards.child(card.of("customer-" + customer.getId(), customer));
        }
        return UiStack.of(
                counter.of(model.calls),
                counter.of(model.mails),
                on(UiAction.primary("New customer")).click(e -> openDialog(editor, new Customer())),
                cards,
                dialog("Edit customer", editor));
    }
}
```

`Customer` is a plain bean with `getId`, `getName`, `getEmail`, `getTags`
and setters; `CustomerStore` hands out copies. How the framework runs all
this, per request, is in [How stateful views work](./stateful-architecture.md#components).
