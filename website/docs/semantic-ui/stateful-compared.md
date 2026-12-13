---
title: Compared with Vaadin and Swing
sidebar_position: 14
---

# Stateful views compared with Vaadin Flow and Swing

[How it compares](./how-it-compares.md) sets semantic-ui as a whole against
HTMX, Inertia and JSON UI formats. This page is narrower. It is for someone
who knows **Vaadin Flow** or **Swing** and wants to see how
[stateful views](./stateful-views.md) differ, and when to pick which.

## In one paragraph

Swing and Vaadin keep **component objects** alive between two clicks, and
you command them: `label.setText(...)`, `dialog.open()`,
`grid.getDataProvider().refreshAll()`. A stateful view keeps only a **small
state object** alive (a few fields, stored as JSON). After every event,
`render(state)` builds the whole tree again, and the framework sends the
browser the difference. You never change a component; you change the state.
Listeners look the same in all three: a lambda on a button.

## The same screen three times

A contact list with *New* and *Edit*, and a dialog with a validated form:
name required with at least 2 characters, e-mail required and well-formed.

### Swing

```java
public class ContactsFrame extends JFrame {

    record Contact(UUID id, String name, String email) { }

    static class ContactTableModel extends AbstractTableModel {
        private final List<Contact> contacts = new ArrayList<>();

        public int getRowCount() { return contacts.size(); }
        public int getColumnCount() { return 2; }
        public String getColumnName(int column) { return column == 0 ? "Name" : "E-mail"; }
        public Object getValueAt(int row, int column) {
            Contact c = contacts.get(row);
            return column == 0 ? c.name() : c.email();
        }
        Contact contactAt(int row) { return contacts.get(row); }

        void save(Contact contact) {
            for (int i = 0; i < contacts.size(); i++) {
                if (contacts.get(i).id().equals(contact.id())) {
                    contacts.set(i, contact);
                    fireTableRowsUpdated(i, i);
                    return;
                }
            }
            contacts.add(contact);
            fireTableRowsInserted(contacts.size() - 1, contacts.size() - 1);
        }
    }

    private final ContactTableModel model = new ContactTableModel();
    private final JTable table = new JTable(model);

    public ContactsFrame() {
        super("Contacts");
        table.setAutoCreateRowSorter(true);

        JButton newButton = new JButton("New");
        newButton.addActionListener(e -> edit(null));
        JButton editButton = new JButton("Edit");
        editButton.addActionListener(e -> {
            int row = table.getSelectedRow();
            if (row >= 0) edit(model.contactAt(table.convertRowIndexToModel(row)));
        });

        JPanel buttons = new JPanel();
        buttons.add(newButton);
        buttons.add(editButton);
        add(buttons, BorderLayout.NORTH);
        add(new JScrollPane(table), BorderLayout.CENTER);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        pack();
    }

    private void edit(Contact contact) {
        JDialog dialog = new JDialog(this, contact == null ? "New contact" : "Edit contact", true);
        JTextField name = new JTextField(contact == null ? "" : contact.name(), 20);
        JTextField email = new JTextField(contact == null ? "" : contact.email(), 20);
        JLabel nameError = errorLabel();
        JLabel emailError = errorLabel();

        JButton save = new JButton("Save");
        save.addActionListener(e -> {
            String n = name.getText().strip();
            String m = email.getText().strip();
            nameError.setText(n.isEmpty() ? "Required." : n.length() < 2 ? "At least 2 characters." : " ");
            emailError.setText(m.isEmpty() ? "Required."
                    : !m.matches("[^@\\s]+@[^@\\s]+\\.[A-Za-z]{2,}") ? "Enter an e-mail address." : " ");
            if (!nameError.getText().isBlank() || !emailError.getText().isBlank()) return;
            model.save(new Contact(contact == null ? UUID.randomUUID() : contact.id(), n, m));
            dialog.dispose();
        });
        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> dialog.dispose());

        JPanel form = new JPanel(new GridLayout(0, 1));
        form.add(new JLabel("Name"));
        form.add(name);
        form.add(nameError);
        form.add(new JLabel("E-mail"));
        form.add(email);
        form.add(emailError);
        JPanel actions = new JPanel();
        actions.add(save);
        actions.add(cancel);
        dialog.add(form, BorderLayout.CENTER);
        dialog.add(actions, BorderLayout.SOUTH);
        dialog.pack();
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);          // blocks until disposed: the dialog is modal
    }

    private static JLabel errorLabel() {
        JLabel label = new JLabel(" ");
        label.setForeground(Color.RED);
        return label;
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new ContactsFrame().setVisible(true));
    }
}
```

The objects *are* the screen. Validation is yours to write, and the table
model holds every row in memory.

### Vaadin Flow

```java
@Route("contacts")
public class ContactsView extends VerticalLayout {

    private final ContactRepository contacts;
    private final Grid<Contact> grid = new Grid<>(Contact.class, false);

    public ContactsView(ContactRepository contacts) {
        this.contacts = contacts;
        grid.addColumn(Contact::getName).setHeader("Name").setSortProperty("name");
        grid.addColumn(Contact::getEmail).setHeader("E-mail");
        grid.addComponentColumn(c -> new Button("Edit", e -> edit(c)));
        grid.setItems(query -> contacts.find(query.getSortOrders(), query.getOffset(), query.getLimit()).stream());
        add(new Button("New", e -> edit(new Contact())), grid);
    }

    private void edit(Contact contact) {
        Dialog dialog = new Dialog();
        dialog.setHeaderTitle(contact.getId() == null ? "New contact" : "Edit contact");
        TextField name = new TextField("Name");
        TextField email = new TextField("E-mail");

        Binder<Contact> binder = new Binder<>(Contact.class);
        binder.forField(name).asRequired("Required.")
                .withValidator(n -> n.length() >= 2, "At least 2 characters.")
                .bind(Contact::getName, Contact::setName);
        binder.forField(email).asRequired("Required.")
                .withValidator(new EmailValidator("Enter an e-mail address."))
                .bind(Contact::getEmail, Contact::setEmail);
        binder.readBean(contact);

        Button save = new Button("Save", e -> {
            if (binder.writeBeanIfValid(contact)) {
                contacts.save(contact);
                grid.getDataProvider().refreshAll();
                dialog.close();
            }
        });
        dialog.add(new FormLayout(name, email));
        dialog.getFooter().add(new Button("Cancel", e -> dialog.close()), save);
        dialog.open();
    }
}
```

`Contact` is a bean with setters here, because `Binder` writes into it. The
grid loads lazily, the dialog is an object you open and close, and the
component tree lives in the user's session until it ends.

### Stateful view

```java
@SuiRoute("/contacts")
public class ContactsView extends SuiView<ContactsView.State> {

    static final FormField<Contact, String> NAME = FormField.text("name", "Name", Contact::name)
            .required().minLength(2);
    static final FormField<Contact, String> EMAIL = FormField.text("email", "E-mail", Contact::email)
            .required().pattern("[^@\\s]+@[^@\\s]+\\.[A-Za-z]{2,}", "Enter an e-mail address.");
    static final FormBinding<Contact> FORM = FormBinding.of(NAME, EMAIL);

    static final TableBinding<Contact> TABLE = TableBinding.of(c -> c.id().toString(),
            TableColumn.of("name", "Name", Contact::name).sortable(),
            TableColumn.of("email", "E-mail", Contact::email));

    public static class State {
        TableState table = new TableState();
        FormState form;      // null = dialog closed
        UUID editing;        // null = a new contact
    }

    private final ContactRepository contacts;

    public ContactsView(ContactRepository contacts) {
        this.contacts = contacts;
    }

    @Override
    protected State initialState(RouteParams params) {
        return new State();
    }

    @Override
    protected UiNode render(State s) {
        if (s.form != null) dialog(contactDialog(s));

        BoundTable table = table("contacts", TABLE, s.table, (offset, limit, sort) ->
                new TableDataSource.Page<>(contacts.find(sort, offset, limit), contacts.count()));
        table.table()
                .action(on(UiAction.primary("new", "New")).click(e -> {
                    s.editing = null;
                    s.form = FORM.stateOf(null);
                }))
                .rowAction(onRow(UiAction.secondary("edit", "Edit")).click(e -> {
                    Contact contact = contacts.get(UUID.fromString(e.rowId()));
                    s.editing = contact.id();
                    s.form = FORM.stateOf(contact);
                }));
        return table.node();
    }

    private UiDialog contactDialog(State s) {
        UiForm form = form("contact-form", FORM, s.form)
                .action(on(UiAction.primary("save", "Save")).click(e ->
                        FORM.submit(e, s.form).ifPresent(v -> {
                            UUID id = s.editing != null ? s.editing : UUID.randomUUID();
                            contacts.save(new Contact(id, v.get(NAME), v.get(EMAIL)));
                            s.form = null;
                        })))
                .action(on(UiAction.secondary("cancel", "Cancel")).click(e -> s.form = null));
        return on(UiDialog.withId("contact-dialog", s.editing == null ? "New contact" : "Edit contact", form))
                .close(e -> s.form = null);
    }
}
```

`Contact` is a record. What survives between clicks is `State`: a table
state, a form state and an id, about a hundred bytes of JSON. The dialog is
open because `s.form` is not `null`; its ×, the backdrop and Escape are an
event like *Cancel*, and `close(...)` clears it. A valid *Save* comes back as two patch
operations: one `APPEND` of the new row, one `REMOVE` of the dialog.

## Side by side

| | **Swing** | **Vaadin Flow** | **Stateful views** |
|---|---|---|---|
| Unit of UI | `JFrame`/`JPanel` with child components | `@Route` component (often a layout) | `SuiView<State>` with `render(state)` |
| What lives between two clicks | The whole component tree, in the JVM | The whole component tree, in the `VaadinSession` | The state object (JSON) and the last page sent |
| Changing a text | `label.setText(...)` | `span.setText(...)` | Change a state field; `render` shows it |
| Opening a dialog | `dialog.setVisible(true)` | `dialog.open()` | Set a state field; `render` calls `dialog(...)` |
| Listeners | `addActionListener(e -> …)` | `addClickListener(e -> …)` or a constructor lambda | `on(node).click(e -> …)`, rebuilt on every render |
| Form binding and validation | None built in (`InputVerifier`, or a library) | `Binder`: converters, validators, Bean Validation, reads and writes beans | `FormBinding`: kinds, rules, cross-field rules, input kept on error; writes beans through setters or builds records (`writeBeanIfValid`, `writeRecordIfValid`); Bean Validation in its own module |
| Tables | `JTable` + `TableModel`, all rows in memory; `TableRowSorter` | `Grid`: lazy loading, sorting, editor, selection, drag and drop, column features | `TableBinding`: one page per render, sorting, pages or *Load more*, editing in the row |
| Reusable parts | Subclass a component | Subclass `Composite` or a layout | `SuiComponent<State>`, placed with `child(...)` |
| Ids | Object references | Generated, `setId` optional | Required on every node with a listener; stable, from your data |
| Where state lives | The desktop process | The server session; a restart loses it, a cluster needs sticky sessions or session replication | A `ViewStateStore` (in memory today) or a signed packet in the client; any node can serve any event |
| Push | Not needed (same process) | `@Push` + `ui.access(...)`, a websocket per UI | `subscribe(topic)` in `render`, `publish(topic)` anywhere; the page fetches its patch over SSE |
| Without JavaScript | Not applicable | No | Yes, by form post and redirect (with the state on the server) |
| Threading | Single EDT; `SwingUtilities.invokeLater` from other threads | Session lock; `ui.access(...)` from other threads | None to manage: one request at a time per instance, views made per request |
| Testing a screen | Robot-style tools, or test the model | Browser tests (TestBench), or UI unit tests (TestBench, Karibu) | Drive the engine and assert on the tree or patch; no browser |
| Desktop or web | Desktop | Web | Web (SPA or HTML); the same tree also renders in the [JavaFX client](./javafx.md) |
| Component catalogue | Large, standard, dated look | Large: grids, charts, rich text, upload, date pickers, layouts, add-on directory | A fixed [node vocabulary](./node-vocabulary.md) plus extensions (chart, calendar, kanban, diagram) |
| Maturity | Since 1998, stable, in maintenance | Flow since 2018, Vaadin since the 2000s; commercial support and tooling | New: version 0.5, the stateful add-on younger still |

A screen test without a browser, driving the engine directly:

```java
var engine = new SuiViewEngine(new ObjectMapper(), new InMemoryViewStateStore(), SuiViewSettings.defaults());
engine.register(() -> new ContactsView(new ContactRepository()));

String address = engine.open("/contacts", RouteParams.empty(), "tester", null).page().getNavigate();
String id = address.substring(address.indexOf("_v=") + 3);
engine.event(id, "new", "click", null, Map.of(), List.of(), "tester", SuiViewEngine.ToastDelivery.INLINE, null);
var answer = (SuiViewEngine.PatchResponse) engine.event(id, "save", "click", null,
        Map.of("name", "A", "email", "nope"), List.of(), "tester", SuiViewEngine.ToastDelivery.INLINE, null);
```

The answer's first operation is a `MERGE` on `name` with *At least 2
characters.*

## Coming from Swing

| Swing | Stateful views |
|---|---|
| `JFrame`, `JPanel` | A `SuiView`; `UiStack` for layout |
| `ActionListener` | `on(node).click(e -> …)` |
| `label.setText(...)` | Change the state; `render` reads it |
| `JDialog.setVisible(true)` | A state field, and `dialog(...)` in `render` while it is set |
| `TableModel` | `TableDataSource`: one page per call, never all rows |
| `fireTableRowsInserted(...)` | Nothing: the diff finds the new row |
| `SwingUtilities.invokeLater` from a worker | `publish(topic)` from any thread; subscribed pages refresh |
| Model/view separation | The state *is* the view model; `render` is the view |

The biggest change is that there is no object to hold on to. A field that
points at a `JTextField` has no counterpart: the next render makes a new
node, and what the user typed arrives with the event.

**The desktop.** This project has a [JavaFX client](./javafx.md) that
paints the same tree with native controls (`TableView`, `TextField`,
`DatePicker`) and sends the same triggers. A stateful view runs there with
the state on the server. Two limits: the JavaFX client does not send the
client-state packet, so `CLIENT` state needs the browser, and it does not
apply patches to list items or table rows yet. Unlike Swing, it still needs a
server to run the view.

## Coming from Vaadin

| Vaadin Flow | Stateful views |
|---|---|
| `@Route` view class | `@SuiRoute` on a `SuiView`, registered with a factory |
| Component fields of the view | Fields of `State` (values, not components) |
| `Binder` | `FormBinding` + `FormState` in the state |
| `binder.forField(name).bind(getter, setter)` | `FormField.text("name", "Name", getter, setter)` |
| `binder.writeBeanIfValid(bean)` | `FORM.writeBeanIfValid(e, s.form, bean)`; records: `writeRecordIfValid` |
| `binder.setBean(bean)` | The bean in the state, `form(id, FORM, s.form, s.bean)`; `validateOnChange()` |
| `BeanValidationBinder` | `BeanValidation.of(validator).bind(Customer.class, FORM)` |
| `Grid` + `DataProvider` / `setItems(query -> …)` | `TableBinding` + `TableDataSource` |
| `Grid` editor | `TableColumn.editable(field)` |
| `dialog.open()` / `close()` | Set or clear a state field |
| `dialog.addDialogCloseActionListener(...)` | `on(dialog).close(e -> …)` |
| `@Push` + `UI.access(...)` | `subscribe(topic)` + `publish(topic)` |
| Session-scoped UI state | The page state: in a server store or a client packet, one per browser tab |
| `Composite<T>` / custom component | `SuiComponent<State>` with `child(...)` |
| `Notification.show(...)` | `toast(...)` |
| `UI.navigate(...)` | `navigate(...)` |

What has no counterpart yet:

- **Converters per field.** `FormField` kinds convert to fixed types (text,
  numbers, dates, select). Vaadin's `withConverter(...)` has no general
  equivalent; a getter/setter pair can convert what cannot fail.
- **The rest of `Binder`.** Status labels, `setReadOnly` for the whole form,
  a validation status listener. Bean Validation runs class-level
  constraints on writes only, and `@Size(max)` is not passed to the browser.
- **Grid features.** Column resizing and reordering, drag and drop, tree
  grid, loading on scroll (`TableBinding` loads more with a button).
- **Theming tools and design system.** Lumo/Material and Vaadin's
  commercial components have no counterpart.
- **A persistent state store.** The shipped store is in memory; JDBC is
  next. Vaadin keeps everything in the session and has the same restart
  problem without session replication.

## Where each is the better choice

**Vaadin Flow**, when:

- you need the component catalogue: an advanced grid, charts, rich text,
  upload, drag and drop, dashboards, a maintained design system;
- your forms need converters per field and the rest of `Binder`'s surface;
- the application is large and long-lived, and commercial support, tooling
  and a big community matter;
- sticky sessions and some memory per user are fine.

**Swing**, when:

- the program runs on the desktop, offline, with no server at all;
- it is an existing Swing application, and rewriting it buys nothing.

**Stateful views**, when:

- you want server-side Java listeners but not server-side component trees:
  the state is a small JSON document, so a cluster needs a shared store
  instead of sticky sessions, or no server state at all (state in the
  client);
- pages must also work without JavaScript;
- the screen should be data: the same tree is read by an agent, rendered as
  HTML, as an SPA or in JavaFX, and diffed for patches;
- the footprint should be small: no Spring needed (the JDK's own HTTP
  server is enough), no websocket, no frontend build;
- you mix it with stateless semantic-ui pages in the same application.

And its limits, from the [reference](./stateful-views.md): the shipped store
is in memory (no persistent store yet); a bound table loads more with a
button, not on scroll; editing in a table row needs the SPA; state in the
client is capped at 4096 bytes and is readable by the user; push needs
JavaScript and reaches only one node with the in-memory bus.
