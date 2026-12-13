---
title: "Components: wiring parent and child"
sidebar_position: 14
---

# Components: wiring parent and child

A **component** is a part of a page with its own state and its own
listeners: an editor, a card, a counter. You write it as a
`SuiComponent<State>`, and a view (or another component) places it.

This page explains how parent and child are connected. Each section covers
one idea. The example is one page, `/customers`, with:

- a **customer editor** in a dialog (`CustomerEditor`);
- inside the editor, a **tag picker** (`TagPicker`): a child of a child;
- a **counter** used twice (`ClickCounter`);
- a **card per customer** (`CustomerCard`): a list of children.

All of it is compiled and running code. The full classes are
[at the end](#the-whole-example).

## 1. The three wires

```mermaid
flowchart LR
  parent["Parent<br/>CustomersPage"]
  child["Child<br/>CustomerEditor"]
  parent -- "state goes down<br/>child(editor, s.editor, new CustomerEditor())" --> child
  child -- "callbacks go up<br/>onSaved(customer)" --> parent
  ids["Ids get a prefix<br/>id(save) becomes editor.save"]
  child -.- ids
```

- **State goes down.** The parent hands the child its state when it places
  it.
- **Callbacks go up.** The child calls functions that the parent gave it.
- **Ids get a prefix.** Every id inside the child starts with the child's
  name, so two children never clash.

That is all the wiring there is. There are no references between living
objects, because nothing lives between two clicks except the state.

## 2. State goes down

The page has **one** state object. The child's state is a **field** in it:

```java
public static class State {
    CustomerEditor.State editor;                              // null = no editor open
    ClickCounter.State calls = new ClickCounter.State();
    ClickCounter.State mails = new ClickCounter.State();
    Map<String, CustomerCard.State> cards = new LinkedHashMap<>();   // one per customer, by id
}
```

Why a field? Between two clicks the framework keeps only this one object, as
JSON. A component object is thrown away after every request, so it cannot
keep anything itself. Its state must be part of the page's state, or it is
lost.

The child only defines its state class. For the counter that is:

```java
public static class State {
    int count;
}
```

`calls` and `mails` are created with the page state, so they exist from the
first render.

**"No editor open" is the parent's decision.** `editor` is `null` until the
user clicks *New customer* or *Edit*, and the parent places the editor only
when the field is set:

```java
if (s.editor != null) dialog(editorDialog(s));
```

Passing `null` to `child(...)` is an error: *child "editor" got no state:
create it in CustomersPage's state before rendering the child*. Check for
`null` first, as above.

## 3. Mounting the child

Inside the parent's `render`, `child(...)` renders the component and returns
its tree:

```java
UiNode editor = child("editor", s.editor, new CustomerEditor()
        .onSaved(customer -> {
            customers.save(customer);
            s.editor = null;
            toast(UiToast.success("Saved " + customer.name() + "."));
        })
        .onCancelled(() -> s.editor = null));
```

The three arguments:

| Argument | What it is |
|---|---|
| `"editor"` | The child's **name**: letters, digits, `-` and `_`, unique within this parent. It becomes the prefix of every id in the child. |
| `s.editor` | The child's **state**: a field of the parent's state. |
| `new CustomerEditor()` | The **component object**: made new in every render, and holds no data between clicks. |

Because the object is new each time, you set everything it needs right
here: callbacks, labels, and services. Services come from the parent, which
got them through its own constructor:

```java
public CustomersPage(CustomerStore customers) {
    this.customers = customers;
}
```

A component may take services in its constructor too (`new CustomerCard(customer)`
gets the customer it shows). It must never keep anything there that has to
survive a click.

## 4. Events come up

The child declares callbacks and calls them from its own listeners. The
parent passes lambdas that change **the parent's** state.

The child (`CustomerEditor`):

```java
private Consumer<Customer> saved = customer -> { };
private Runnable cancelled = () -> { };

public CustomerEditor onSaved(Consumer<Customer> listener) {
    this.saved = listener;
    return this;
}

public CustomerEditor onCancelled(Runnable listener) {
    this.cancelled = listener;
    return this;
}
```

```java
.action(on(UiAction.primary(id("save"), "Save")).click(e ->
        FORM.submit(e, s.form).ifPresent(v -> saved.accept(new Customer(
                s.customerId != null ? s.customerId : UUID.randomUUID(),
                v.get(NAME), List.copyOf(s.tags.tags))))))
.action(on(UiAction.secondary(id("cancel"), "Cancel")).click(e -> cancelled.run()));
```

The parent: the `onSaved`/`onCancelled` lambdas in [section 3](#3-mounting-the-child).
It saves the customer, closes the dialog by clearing `s.editor`, and shows
a toast.

The split is strict:

- The child **never touches the parent's state**. It does not know the
  parent exists, only its callbacks.
- The parent **never reaches into the child's widgets**. It gets a
  `Customer`, not a text field.
- Saving is the parent's business. The editor checks the form and hands
  over a finished `Customer`; the parent decides what happens with it.

A callback runs inside the same click, so everything it changes is in the
same answer. A valid *Save* came back as one patch: the card's name changed,
the dialog removed, a toast.

## 5. The parent tells the child something

You cannot call a method on a living child, because there is none. To tell
the child something, the parent **changes the child's state**, and the next
render shows it.

*Edit* on a card opens the editor for that customer:

```java
.onEdit(() -> s.editor = CustomerEditor.State.forCustomer(customer))
```

`forCustomer` is a small factory on the child's state class. It is the
child's own way of saying "this is how I start for a customer":

```java
public static State forCustomer(Customer customer) {
    State s = new State();
    s.customerId = customer.id();
    s.form = FORM.stateOf(customer);
    s.tags = TagPicker.State.of(customer.tags());
    return s;
}
```

To reset a child, replace its state. To remove it, set the field to `null`
and stop calling `child(...)`.

## 6. Ids and names

Inside a component, write every id through `id(...)`:

```java
@Override
protected UiNode render(State s) {
    return UiStack.of(id("root")).direction(UiStack.Direction.HORIZONTAL)
            .child(UiText.of(id("count"), label + ": " + s.count))
            .child(on(UiAction.secondary(id("inc"), "+1")).click(e -> s.count++));
}
```

Placed as `child("calls", …)`, `id("inc")` is `calls.inc`. Placed as
`child("mails", …)`, it is `mails.inc`. That is how the same component sits
on the page twice:

```java
UiStack counters = UiStack.of("counters").direction(UiStack.Direction.HORIZONTAL)
        .child(child("calls", s.calls, new ClickCounter("Calls")))
        .child(child("mails", s.mails, new ClickCounter("Mails")));
```

Two names, two prefixes, two state fields. A click on `calls.inc` changes
only `s.calls`.

**Every** id, not only the ones with listeners: nodes, dialogs, form
fields, and the target of `payload(...)`. Ids are how the browser finds a
node and how a patch addresses it. A field's id is also the name its value
is sent under.

**Reading values by their local name.** The browser sends
`editor.name`. The editor's listener reads `e.value("name")`, because the
framework strips the child's prefix before the listener runs. With a
`FormBinding` you do not even do that: `form("form", FORM, s.form)` names
the fields through `id(...)`, and `FORM.submit(e, s.form)` reads them back.

**A parent reading a child's form.** When the parent's own button saves —
one *Save* for a page made of several child forms —, `e.child(name)` is the
event as that child sees it: `ADDRESS_FORM.submit(e.child("billing"),
s.billing.form)`. Deeper children chain: `e.child("shipping").child("address")`.
The button's `payload(...)` must cover the children's fields.

A listener bound to an id that did not go through `id(...)` stops the
render with an error that names it: *"inc" is not an id of BadId "a" —
spell it id("inc")*. A plain field id is not caught that way; see
[common mistakes](#10-common-mistakes).

## 7. Children of children

A component can place components too. The editor places the tag picker
inside its form:

```java
.content(child("tags", s.tags, new TagPicker().onChanged(() -> s.tagsChanged = true)))
.content(UiText.of(id("unsaved"), s.tagsChanged ? "Tags changed, not saved yet." : ""))
```

Everything nests the same way, one level at a time:

| | Page | Editor | Tag picker |
|---|---|---|---|
| Ids | `new` | `editor.save` | `editor.tags.tag-vip` |
| State | `s.editor` | `s.editor.tags` | its `tags` list |
| Callbacks | gets `onSaved(customer)` | gets `onChanged()`, calls `saved` | calls `changed` |

The tag picker tells the editor "something changed"; the editor marks
`tagsChanged` in its own state. The page hears nothing of it until the
editor calls `onSaved`, and then reads the tags from the `Customer` it is
handed. Each level knows only its direct child.

The tag picker's buttons sit inside the editor's form, so a click on one
also sends the name the user typed. Nothing reads it, and the field keeps
what was typed: the patch is a `MERGE` of the button's label and of the
*unsaved* text, nothing else.

## 8. Lists of children

One component per item, named after the item's id, with the states in a
map in the parent's state:

```java
UiStack cards = UiStack.of("cards");
for (Customer customer : customers.all()) {
    String key = customer.id().toString();
    CustomerCard.State card = s.cards.computeIfAbsent(key, k -> new CustomerCard.State());
    cards.child(child("card-" + key, card, new CustomerCard(customer)
            .onEdit(() -> s.editor = CustomerEditor.State.forCustomer(customer))
            .onDelete(() -> {
                customers.delete(customer.id());
                s.cards.remove(key);
                toast(UiToast.success("Deleted " + customer.name() + "."));
            })));
}
```

What to know:

- **The name comes from the data** (`"card-" + id`), never from the loop
  index. Otherwise, after a delete, every card below takes over the state
  of the one above it.
- **The state is created in `render`.** The parent cannot know in
  `initialState` which customers will exist later, so `computeIfAbsent`
  creates a card's state the first time the card is rendered. This is the
  one place where `render` writes to the state. It is safe because it only
  adds a default, which every render would add the same way.
- **Clean up yourself.** When a customer goes, remove its entry
  (`s.cards.remove(key)`). The framework does not prune the map. A
  customer deleted by someone else leaves an unused entry behind until
  you prune it.
- **The ids get long.** With UUIDs, a card's button is
  `card-8c8d357b-5e87-3bba-8d45-197626bd5759.toggle`. That is fine, just
  not pretty.

The customer itself is not in the card's state. It comes in through the
constructor, fresh from the store in every render. The card's state only
holds what the user chose: `expanded` and `confirmingDelete`.

## 9. Dialogs, toasts, navigation from a child

A component can call everything a view can, except `title`:

| Call | In a component |
|---|---|
| `on(...)`, `onRow(...)` | Yes; ids through `id(...)` |
| `dialog(...)` | Yes; the dialog's id through `id(...)` |
| `toast(...)` | Yes |
| `navigate(...)` | Yes |
| `subscribe(topic)` | Yes |
| `context()` | Yes |
| `form(...)`, `table(...)`, `child(...)` | Yes; ids are prefixed for you |
| `title(...)` | No: only a view sets the browser title |

The card's *Delete* opens a confirmation dialog of the card's own. Like any
dialog, it is state:

```java
if (s.confirmingDelete) dialog(confirmDialog(s));
```

```java
return on(UiDialog.withId(id("confirm"), "Delete customer", body)).close(e -> s.confirmingDelete = false);
```

Its ×, the backdrop and Escape are an event like *Keep*: `close(...)`
clears the flag. A dialog without a close listener stays open when the user
tries to close it.

Should a child show a toast itself, or ask the parent? If the message is
about what the child did, the child can show it. If it is about what the
parent did with the result (here: "Saved", "Deleted"), the parent shows it
in its callback, as in this example.

## 10. Common mistakes

| You see | Cause | Fix |
|---|---|---|
| An error: *"inc" is not an id of … — spell it id("inc")* | A node with a listener got a plain id | Write `id("inc")` |
| A patch updates the wrong field, or values of two instances mix | A field or node id without `id(...)`: two instances render the same id | Every id through `id(...)`, also field ids |
| A click does nothing; the counter stays at 0 | The child's state was made in `render` (`child("a", new Counter.State(), …)`), so each render starts from a new one | Keep it in a field of the parent's state |
| A value kept in a field of the component is gone after the click | The component object is new on every render | Put it in the component's `State` |
| An error: *two children named "a"* | Two `child(...)` calls with the same name in one parent | Names from the data, unique per parent |
| An error: *child "a" got no state* | The state field is `null` | Create it, or don't place the child while it is `null` |
| An error: *already rendered as "a"; make a new one per child* | One component object passed to `child(...)` twice | `new` it for each `child(...)` |
| The state changes without a click | A callback called while rendering (`saved.accept(...)` in `render`) | Call callbacks only from listeners |
| What the user typed is gone after a click elsewhere in the component | A node was added or removed in a form, so the form was replaced instead of merged | Keep the structure stable: render the node always, change its text |

## Checklist

When you write a component:

1. A `public static class State` with plain fields: what the user chose,
   never loaded data.
2. Static factories on `State` for the ways it starts (`forNewCustomer()`,
   `forCustomer(c)`).
3. Every id through `id(...)`, including fields and dialogs.
4. Services and the data to show through the constructor; nothing kept
   there between clicks.
5. Callbacks (`onSaved`, `onCancelled`, `onChanged`) that return `this`,
   called only from listeners.
6. The parent keeps the child's state in its own state, creates it, sets
   it to `null` to remove the child, and places the child with
   `child(name, state, new Component(...))` in `render`.

More:

- [Overview and reference: Components](./stateful-views.md#components), the
  short version.
- [Tutorial, step 5](./stateful-tutorial.md#5-turning-the-form-into-a-component),
  a form turned into a component.
- [How it works: Components](./stateful-architecture.md#components), how
  prefixes and the one listener table work underneath.

## The whole example

Imports are left out. `Customer` is `record Customer(UUID id, String name, List<String> tags)`,
and `CustomerStore` keeps customers in memory.

<details>
<summary><code>CustomersPage.java</code></summary>

```java
@SuiRoute("/customers")
public class CustomersPage extends SuiView<CustomersPage.State> {

    public static class State {
        CustomerEditor.State editor;                              // null = no editor open
        ClickCounter.State calls = new ClickCounter.State();
        ClickCounter.State mails = new ClickCounter.State();
        Map<String, CustomerCard.State> cards = new LinkedHashMap<>();   // one per customer, by id
    }

    private final CustomerStore customers;

    public CustomersPage(CustomerStore customers) {
        this.customers = customers;
    }

    @Override
    protected State initialState(RouteParams params) {
        return new State();
    }

    @Override
    protected UiNode render(State s) {
        if (s.editor != null) dialog(editorDialog(s));

        UiStack counters = UiStack.of("counters").direction(UiStack.Direction.HORIZONTAL)
                .child(child("calls", s.calls, new ClickCounter("Calls")))
                .child(child("mails", s.mails, new ClickCounter("Mails")));

        UiStack cards = UiStack.of("cards");
        for (Customer customer : customers.all()) {
            String key = customer.id().toString();
            CustomerCard.State card = s.cards.computeIfAbsent(key, k -> new CustomerCard.State());
            cards.child(child("card-" + key, card, new CustomerCard(customer)
                    .onEdit(() -> s.editor = CustomerEditor.State.forCustomer(customer))
                    .onDelete(() -> {
                        customers.delete(customer.id());
                        s.cards.remove(key);
                        toast(UiToast.success("Deleted " + customer.name() + "."));
                    })));
        }

        return UiStack.of("page")
                .child(counters)
                .child(on(UiAction.primary("new", "New customer"))
                        .click(e -> s.editor = CustomerEditor.State.forNewCustomer()))
                .child(cards);
    }

    private UiDialog editorDialog(State s) {
        UiNode editor = child("editor", s.editor, new CustomerEditor()
                .onSaved(customer -> {
                    customers.save(customer);
                    s.editor = null;
                    toast(UiToast.success("Saved " + customer.name() + "."));
                })
                .onCancelled(() -> s.editor = null));
        return on(UiDialog.withId("editor-dialog", s.editor.customerId == null ? "New customer" : "Edit customer", editor))
                .close(e -> s.editor = null);
    }
}
```

</details>

<details>
<summary><code>CustomerEditor.java</code></summary>

```java
/** Edits one customer: a name and its tags. Saving is the parent's business. */
public class CustomerEditor extends SuiComponent<CustomerEditor.State> {

    static final FormField<Customer, String> NAME = FormField.text("name", "Name", Customer::name)
            .required().minLength(2);
    static final FormBinding<Customer> FORM = FormBinding.of(NAME);

    public static class State {
        UUID customerId;          // null = a new customer
        FormState form;
        TagPicker.State tags;     // the nested child's state
        boolean tagsChanged;

        public static State forNewCustomer() {
            State s = new State();
            s.form = FORM.stateOf(null);
            s.tags = new TagPicker.State();
            return s;
        }

        public static State forCustomer(Customer customer) {
            State s = new State();
            s.customerId = customer.id();
            s.form = FORM.stateOf(customer);
            s.tags = TagPicker.State.of(customer.tags());
            return s;
        }
    }

    private Consumer<Customer> saved = customer -> { };
    private Runnable cancelled = () -> { };

    public CustomerEditor onSaved(Consumer<Customer> listener) {
        this.saved = listener;
        return this;
    }

    public CustomerEditor onCancelled(Runnable listener) {
        this.cancelled = listener;
        return this;
    }

    @Override
    protected UiNode render(State s) {
        return form("form", FORM, s.form)
                .content(child("tags", s.tags, new TagPicker().onChanged(() -> s.tagsChanged = true)))
                .content(UiText.of(id("unsaved"), s.tagsChanged ? "Tags changed, not saved yet." : ""))
                .action(on(UiAction.primary(id("save"), "Save")).click(e ->
                        FORM.submit(e, s.form).ifPresent(v -> saved.accept(new Customer(
                                s.customerId != null ? s.customerId : UUID.randomUUID(),
                                v.get(NAME), List.copyOf(s.tags.tags))))))
                .action(on(UiAction.secondary(id("cancel"), "Cancel")).click(e -> cancelled.run()));
    }
}
```

</details>

<details>
<summary><code>TagPicker.java</code></summary>

```java
/** Picks tags from a fixed list: a button per tag, on or off. */
public class TagPicker extends SuiComponent<TagPicker.State> {

    static final List<String> ALL_TAGS = List.of("vip", "newsletter", "b2b");

    public static class State {
        List<String> tags = new ArrayList<>();

        static State of(List<String> tags) {
            State s = new State();
            s.tags.addAll(tags);
            return s;
        }
    }

    private Runnable changed = () -> { };

    public TagPicker onChanged(Runnable listener) {
        this.changed = listener;
        return this;
    }

    @Override
    protected UiNode render(State s) {
        UiStack row = UiStack.of(id("root")).direction(UiStack.Direction.HORIZONTAL);
        for (String tag : ALL_TAGS) {
            boolean on = s.tags.contains(tag);
            row.child(on(UiAction.secondary(id("tag-" + tag), (on ? "✓ " : "+ ") + tag)).click(e -> {
                if (on) s.tags.remove(tag);
                else s.tags.add(tag);
                changed.run();
            }));
        }
        return row;
    }
}
```

</details>

<details>
<summary><code>CustomerCard.java</code></summary>

```java
/** One customer in the list: name, details on demand, Edit, Delete with a confirmation. */
public class CustomerCard extends SuiComponent<CustomerCard.State> {

    public static class State {
        boolean expanded;
        boolean confirmingDelete;
    }

    private final Customer customer;
    private Runnable edit = () -> { };
    private Runnable delete = () -> { };

    public CustomerCard(Customer customer) {
        this.customer = customer;
    }

    public CustomerCard onEdit(Runnable listener) {
        this.edit = listener;
        return this;
    }

    public CustomerCard onDelete(Runnable listener) {
        this.delete = listener;
        return this;
    }

    @Override
    protected UiNode render(State s) {
        if (s.confirmingDelete) dialog(confirmDialog(s));

        UiStack card = UiStack.of(id("card"))
                .child(UiText.of(id("name"), customer.name()))
                .child(on(UiAction.secondary(id("toggle"), s.expanded ? "Less" : "More"))
                        .click(e -> s.expanded = !s.expanded))
                .child(on(UiAction.secondary(id("edit"), "Edit")).click(e -> edit.run()))
                .child(on(UiAction.danger(id("delete"), "Delete")).click(e -> s.confirmingDelete = true));
        if (s.expanded) card.child(UiText.of(id("tags"), "Tags: " + String.join(", ", customer.tags())));
        return card;
    }

    private UiDialog confirmDialog(State s) {
        UiStack body = UiStack.of(id("confirm-body"))
                .child(UiText.of(id("confirm-text"), "Delete " + customer.name() + "?"))
                .child(on(UiAction.danger(id("confirm-yes"), "Delete")).click(e -> {
                    s.confirmingDelete = false;
                    delete.run();
                }))
                .child(on(UiAction.secondary(id("confirm-no"), "Keep")).click(e -> s.confirmingDelete = false));
        return on(UiDialog.withId(id("confirm"), "Delete customer", body)).close(e -> s.confirmingDelete = false);
    }
}
```

</details>

<details>
<summary><code>ClickCounter.java</code></summary>

```java
public class ClickCounter extends SuiComponent<ClickCounter.State> {

    public static class State {
        int count;
    }

    private final String label;

    public ClickCounter(String label) {
        this.label = label;
    }

    @Override
    protected UiNode render(State s) {
        return UiStack.of(id("root")).direction(UiStack.Direction.HORIZONTAL)
                .child(UiText.of(id("count"), label + ": " + s.count))
                .child(on(UiAction.secondary(id("inc"), "+1")).click(e -> s.count++));
    }
}
```

</details>
