---
title: Field
---

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

# `field` — one labelled input

**`UiField`** is a single labelled value: a label, an optional hint, an optional
error, and one control whose kind is chosen by `fieldType`. It is the only node
that produces a submittable input, and it does so only when `editable` is
`true` — otherwise it renders the value as plain text.

Fields normally sit in a [`form`](./form.md)'s `fields` list or a
[`detail`](./detail.md), but they are ordinary nodes: drop them anywhere in a
layout tree and, as long as they end up inside a `<form>` element, they are
collected with the rest of the payload.

<iframe
  src="/mc-semantic-ui/embed/node.html?spec=field"
  title="Live: UiField"
  loading="lazy"
  style={{width: '100%', height: '440px', border: '1px solid var(--ifm-color-emphasis-300)', borderRadius: '8px'}}
></iframe>

*Live — six field types plus a read-only one ("SKU", no `editable`) and one
carrying a `validationError`. Toggling "Active" fires its `onChange` trigger,
which reports the new value without submitting anything.*

## Fields

| Field | Type | Meaning |
|---|---|---|
| `id` | `String` | Node id. Becomes the wrapper's DOM `id` **and** the control's `name` — so it is the key in the submitted payload. The control itself gets `<id>__input`. |
| `label` | `String` | The `<label>` text. Required in practice. |
| `fieldType` | `FieldType` | Which control to render. See the table below. |
| `value` | `Object` | Current value. Rendered as text when not `editable`. |
| `editable` | `boolean` | Defaults to `false` (read-only span). `true` renders a real input. |
| `required` | `boolean` | Appends a `*` marker to the label. |
| `placeholder` | `String` | Placeholder text. Emitted for `TEXT`, `REFERENCE` and any unrecognised type. |
| `hint` | `String` | Small helper text below the control. |
| `icon` | `String` | Leading in-field icon token. Decorative, and only rendered when `editable`. See [icons](./icon.md). |
| `trailing` | `UiAction` | Action rendered on the control's row, right of the input — a Browse… next to a path field, an Encrypt next to a key field. Editable fields only. |
| `validationError` | `String` | Per-field error message; also puts the wrapper into its error style. |
| `options` | `List<Option>` | Choices for `SELECT` / `MULTISELECT`. Each `Option` has `value` and `label`. |
| `min` | `String` | Lower bound, verbatim `min` attribute. Numeric, date and time types. |
| `max` | `String` | Upper bound, verbatim `max` attribute. |
| `step` | `String` | Step granularity, verbatim `step` attribute (e.g. `"0.01"`). |
| `submitOnEnter` | `boolean` | `TEXTAREA` only: Enter submits the surrounding form, Shift+Enter inserts a newline. |
| `submitOnChange` | `boolean` | Any change to the value submits the surrounding form. |
| `onChange` | `UiTrigger` | Trigger fired on `change`, carrying the surrounding form's values as payload. Preferred over `submitOnChange` when only part of the UI should react. |
| `accept` | `String` | `FILE` only: the HTML `accept` filter (`"image/*"`, `".pdf,.docx"`). |
| `multiple` | `boolean` | `FILE` only: allow selecting more than one file. |
| `expanded` | `boolean` | `SELECT` / `MULTISELECT` only: show every option at once — radio buttons for `SELECT`, checkboxes for `MULTISELECT`. Set with `.asRadio()` / `.asCheckboxes()`. The submitted value keeps its shape. |
| `editorHeight` | `string` | `RICHTEXT` only: the height of the whole editor, toolbar included, as a CSS length (`"320px"`, `"20rem"`, `"40vh"`). The toolbar stays, the text scrolls. Set with `.editorHeight("320px")`; anything but a length is refused. |
| `fill` | `boolean` | `RICHTEXT` only: the field fills the height of its flex parent, toolbar fixed, text scrolling. Set with `.fill()`. |
| `orderable` | `boolean` | Expanded `MULTISELECT` only: checked options lead the list with move-up/down buttons, and the list is submitted in the order shown. Set with `.orderable()`, which implies `.asCheckboxes()`. The buttons need the SPA EventBus or JavaFX. |
| `suggest` | `UiTrigger` | Suggestions while typing, from `GET <url>?q=<token>`. `TEXT`, `TEXTAREA`, `SELECT` and `MULTISELECT`; see [suggestions](#suggestions-while-typing). Only the trigger's `url` is used. |
| `suggestSeparator` | `String` | `TEXT` / `TEXTAREA` with `suggest`: what separates entries (`","` for recipients). Unset: the whole value is one entry. |
| `suggestMinChars` | `int` | Characters the entry needs before suggestions are asked for. Default `1`. |
| `suggestDebounceMs` | `int` | Pause after the last keystroke before they are asked for, in milliseconds. Default `200`. |
| `suggestTrigger` | `String` | `TEXT` / `TEXTAREA`: the character that opens the field's own list (`"/"`). Set with `suggest(trigger, suggestions)`; see [a command list](#a-command-list-behind-a-trigger). |
| `suggestions` | `List<UiSuggestion>` | The entries of that list: `value`, and optionally `label`, `description`, `group`. |
| `cssClass` | `String` | Extra CSS class on the field wrapper. |

### Field types

| `fieldType` | Renders as | Extra fields that apply |
|---|---|---|
| `TEXT` | `<input type="text">` | `placeholder`, `icon` |
| `TEXTAREA` | `<textarea rows="4">` | `submitOnEnter` |
| `RICHTEXT` | an editable area with a formatting toolbar, and a hidden input carrying the HTML | `placeholder` — the value is an HTML string, submitted as a string under the field id like a `TEXTAREA`'s. See [Rich text](#rich-text) below. |
| `PASSWORD` | `<input type="password">` + eye toggle | `placeholder` — the built-in toggle flips the input to plain text and back; the value never leaves the field |
| `NUMBER` | `<input type="number">` | `min`, `max`, `step` |
| `CURRENCY` | `<input type="number">` | `min`, `max`, `step` (use `"0.01"`) |
| `PERCENT` | `<input type="number">` | `min`, `max`, `step` |
| `DATE` | `<input type="date">` | `min`, `max`, `step` — `yyyy-MM-dd` |
| `DATETIME` | `<input type="datetime-local">` | `min`, `max`, `step` — `yyyy-MM-ddTHH:mm` |
| `TIME` | `<input type="time">` | `min`, `max` — `HH:mm`; `step` in seconds, or `.minutes(15)`: the field carries a datalist of exactly those times, which is what makes the browser's picker offer only them (its own minute list ignores `step`), and a value typed in between is rounded to the nearest one. `UiField.time(id, label, "08:30")`, or a `LocalTime` |
| `BOOLEAN` | `<input type="checkbox">` | `value` (truthy = checked) |
| `SELECT` | `<select>`, or radio buttons when `expanded` | `options` |
| `MULTISELECT` | `<select multiple>`, or checkboxes when `expanded` | `options`, `orderable`; `value` may be a list or a comma-separated string |
| `FILE` | `<input type="file">` | `accept`, `multiple` |
| `REFERENCE` | `<input type="text">` | `placeholder`, `icon` — a semantic marker for a foreign-key value; the renderer treats it like `TEXT` |
| `HIDDEN` | `<input type="hidden">` — no wrapper, no label | `value` only — submitted whether or not the field is `editable` |

`PASSWORD` builds the reveal toggle in: the eye button (wired by the event
bus) switches the input between `password` and `text`, so an admin can check
what is in the field before saving. Factory: `UiField.password(id, label,
value)`.

`HIDDEN` carries a value the user never sees — a record id, a version for
optimistic locking, the context the server needs back on submit. Nothing is
drawn: the input stands alone with the field id as both DOM `id` and `name`,
and a [`detail`](./detail.md) leaves it out. Factory: `UiField.hidden(id,
value)`. This is a different thing from `.hidden()` on any node, which only
takes a visible field out of the layout for a while.

### Radio buttons and checkboxes

A choice with few options often reads better with every option on screen.
`.asRadio()` turns a `SELECT` into a group of radio buttons, `.asCheckboxes()`
a `MULTISELECT` into a group of checkboxes. The value keeps its shape — one
string, or a list of strings — so a handler that reads a dropdown reads the
group the same way.

One difference to plan for: a radio group can have nothing chosen. When
`value` is null or matches no option, no radio is checked and the field
submits `null` (a native form post sends no key at all). A dropdown in the
browser never gets there, because the browser selects its first option when
none is marked. Set
a `value` if the server needs one, or treat `null` as "not chosen". Likewise a
checkbox group with nothing checked submits `[]` over the SPA, and no key in a
native form post.

Which options start checked or selected follows one rule on every renderer,
for dropdowns and groups alike: for a `MULTISELECT` the option's value is in
`value` (a list or array, or a comma-separated string with each part trimmed —
`"a,"` is `a` and the empty value; blank means none), for a `SELECT` it equals
`value` as text. Values are compared as JavaScript prints them, so `0` selects
`"0"`, `2.0` selects `"2"`, and `null` selects nothing — not even an option
whose value is `""`. A `null` entry in `options` is skipped; an option without
a value is drawn and submits `""`.

`.orderable()` goes one step further for a list whose order matters — a
preference ranking, fallback models tried top to bottom. The checked options
come first, in the order of `value`, the rest follow in option order; each
checked row carries move-up and move-down buttons, and the list comes back in
the order shown. Checking an option appends it to the end of the checked ones;
unchecking returns it to its place among the unchecked ones — exactly where a
re-render from the server puts it, so a form that answers each change with a
fresh render does not shuffle rows under the user's cursor. Reordering counts
as a change: `onChange` and `submitOnChange` fire once the move clicks pause,
not once per step, and not at all when a tick or a submit reports the order
first. The move buttons need the SPA EventBus (or the JavaFX client) and show
only inside the part of the page a bus drives; on a page rendered without one
they are not shown, and the order is the one the server rendered.

`submitOnChange` and `onChange` work with every type but `HIDDEN`; `icon` with
every single-line control — not with `HIDDEN` or a radio / checkbox group. `CURRENCY` and
`PERCENT` are semantic labels only: the renderer emits the same number input as
`NUMBER`, so format the display value yourself for the read-only case.

### Suggestions while typing

A field with `suggest` asks the server what fits what the user is typing and
offers it in a dropdown under the field. A recipient line is the classic case:

```java
UiField.text("to", "To", "").asEditable()
    .suggest(UiTrigger.go("/contacts/suggest"))
    .suggestSeparator(",");
```

The browser sends `GET /contacts/suggest?q=an` for the entry under the caret,
once typing has paused (`suggestDebounceMs`, 200 by default) and the entry
has `suggestMinChars` characters (1 by default). The server answers a plain
JSON array — `label` defaults to the value, `detail` is an optional second
line:

```json
[
  { "value": "anna@example.com",    "label": "Anna Muster <anna@example.com>", "detail": "Sales" },
  { "value": "andreas@example.com", "label": "Andreas Brunner <andreas@example.com>" }
]
```

```java
@GetMapping("/contacts/suggest")
List<Map<String, String>> suggest(@RequestParam String q) {
    return contacts.search(q, 8).stream()
            .map(c -> Map.of("value", c.email(), "label", c.name() + " <" + c.email() + ">"))
            .toList();
}
```

Up to eight are shown. The arrow keys move through them, Enter or Tab takes
the highlighted one, Escape closes the list, a click takes one too;
Shift+Tab goes back to the field before as usual, and with no suggestions
there is no list. In a text field nothing is highlighted until an arrow key
says so — an address the user typed that is not among the suggestions
survives Enter and Tab. A pick replaces only the entry under the caret, and
with a separator it appends `", "` so the next address can be typed — the
line reads `anna@example.com, andreas@example.com, ` and is submitted as
that one string. A separator that is itself whitespace (`"\n"`, one entry
per line) gets no space after it. Then the field's ordinary `input` and `change` fire, so `onChange`,
`submitOnChange` and every harvest of the form see the new value.

The request is a same-origin GET with the page's credentials, like the bus's
own requests, but it neither marks the field busy nor shows the loading
indicator, and the latest request wins: a newer question aborts the one still
out, and a late answer to an older one is dropped.

**A searchable dropdown.** On a `SELECT` the options come from the server as
the user types. The field shows the picked option's label in a text box and
submits its value from a hidden input, exactly like a `<select>`. The first
suggestion is highlighted, so typing a few letters and pressing Enter picks
it; Enter in the box never submits the form. Typed text that was not picked
is undone when the field loses focus, and a box the user emptied clears the
pick. `options` need hold only what the page already knows — the current
pick, so its label shows:

```java
UiField.select("owner", "Owner", "u2", List.of(UiField.Option.of("u2", "Bert Keller")))
    .asEditable().suggest(UiTrigger.go("/people/suggest"));
```

**Chips.** On a `MULTISELECT` each pick becomes a chip with a remove button,
and the text box after the chips searches for the next one; Backspace in the
empty box takes the last chip back out, and a value already picked is not
offered again. The field submits a list of values, an empty list when there
are no chips. A picked value no option knows shows as its own label.

The labels of picks that came from the server live on the page. A `MERGE`
that redraws the field keeps them; a server that redraws the field itself
(`REPLACE`, a new page) sends `options` for the values it holds, as for any
select.

```java
UiField.multiselect("labels", "Labels", List.of("urgent"), List.of(UiField.Option.of("urgent", "Urgent")))
    .asEditable().suggest(UiTrigger.go("/labels/suggest"));
```

It works the same inside a form and inside a dialog — there too the request
goes out with the bus's fetch, so a fetcher set with `setFetcher` applies —
and the list hangs off the page with fixed positioning, above dialogs, so no
scrolling container cuts it. An expanded choice (radios, checkboxes) and a read-only field ignore
`suggest`. It needs the browser bundle; without JavaScript a text field is
a text field and a SELECT or MULTISELECT keeps its current value. **JavaFX**
shows the field without suggestions: a SELECT or MULTISELECT offers the
`options` it was given.

### A command list behind a trigger

A chat composer offers its commands when the message starts with `/`. The
entries travel with the field, so nothing is asked of the server while the
user types:

```java
UiField.textarea("message", "Message", "").asEditable().submitOnEnter()
    .suggest("/", List.of(
        UiSuggestion.of("/compact", "Shorten the conversation so far").group("Commands"),
        UiSuggestion.of("/fork", "Continue in a child session").group("Commands"),
        UiSuggestion.of("/review", "Review the open changes").group("Skills")));
```

```json
{ "type": "field", "id": "message", "fieldType": "TEXTAREA", "editable": true, "submitOnEnter": true,
  "suggestTrigger": "/",
  "suggestions": [
    { "value": "/compact", "description": "Shorten the conversation so far", "group": "Commands" },
    { "value": "/fork", "description": "Continue in a child session", "group": "Commands" },
    { "value": "/review", "description": "Review the open changes", "group": "Skills" }
  ] }
```

A `UiSuggestion` has a `value` — what a pick writes, trigger included — a
`label` the list shows (the value when unset), a `description` as a second
line, and a `group`: entries of one group stand together under its name.

The list is open while the text starts with the trigger and no whitespace
stands between it and the caret, and it shows the entries that fit what was
typed after the trigger, ignoring case: first those whose value or label
starts with it, then those that contain it. When nothing fits there is no
list. The first entry is marked; the arrow keys move the mark and wrap, Enter
or Tab takes the marked entry, a click takes one too, Escape closes the list
and leaves the text, and so does leaving the field. A pick replaces the first
word with the entry's value and a space, puts the caret behind it and sends
the field's `input` — not `change`: a command is the start of a message, so
`submitOnChange` and `onChange` wait until the user is done, as with typing.

While the list is open, Enter belongs to it: a `submitOnEnter` textarea does
not submit, and a dialog does not close on Escape. With the list closed both
keys do what they always did.

The list is the one `suggest(UiTrigger)` uses — the same listbox, combobox
semantics and classes (`sui-suggest-list`, `sui-suggest-option`, and
`sui-suggest-group` for a heading) — placed under the field, or above it when
there is no room below, as at the bottom of a chat. Both can be set on one
field: the list answers behind the trigger, the server for any other text.
For an editable `TEXT` or `TEXTAREA`; it needs the browser bundle, and
**JavaFX** shows the field without it.

### Rich text

`RICHTEXT` is formatted text. The value is an HTML string, and it comes back
as a string under the field id exactly like a `TEXTAREA`'s — the server stores
and renders HTML, nothing else changes.

```java
UiField.richtext("notes", "Notes", "<p>Ships in <b>two sizes</b>.</p>")
    .asEditable().asRequired().placeholder("Formatted notes");
```

What the field gives the user:

| | |
|---|---|
| Toolbar | bold, italic, underline, bulleted list, numbered list, link, quote, remove formatting — and the usual shortcuts (Ctrl/⌘-B, -I, -U) |
| Pasting | reduced to that same vocabulary on the client: `script`, `style`, `link`, `meta`, `iframe` and form controls are dropped with their content, other unknown tags are unwrapped, every attribute is dropped but a safe `href` on a link and `src`/`alt`/`width`/`height` on an image. Plain text becomes paragraphs. |
| Images | an image on the clipboard (a screenshot, a copied picture) is embedded as a `data:` URL, scaled to at most 1280px on its longer side; a click on an image shows a corner handle that resizes it, written as `width`/`height` attributes; dragging moves it |
| `onChange`, `submitOnChange` | as on a textarea: a change is reported when the editor loses focus |
| Read-only | the HTML shown as formatted text |

**A `MERGE` of `value` replaces the content**, whether or not the editor has
focus — a quick action or a "Use this text" button can push new HTML into the
field while the user is in it. A merge of anything else (a `validationError`,
say) keeps what the user typed, as for every field.

**Height.** Left alone, the editor grows with its content, and a long text
takes the toolbar out of view with it. A reply to a long HTML mail, say,
leaves the toolbar out of reach. Bound the height and the toolbar stays while
only the text scrolls:

```java
// A fixed height for the whole editor, toolbar included
UiField.richtext("reply", "Reply", quoted).asEditable().editorHeight("320px");

// All the height the flex parent gives it: a dialog body between a fixed
// header and fixed buttons
UiField.richtext("reply", "Reply", quoted).asEditable().fill();
```

`fill()` makes the field a flex item (`flex: 1 1 auto; min-height: 0`) and
hands the room on to the editor box. It fills only what it is given, so every
container above it has to be a flex column that gives it room, with
`min-height: 0` where one would otherwise grow to its content.

**Every value is sanitised before it is shown** — read-only and in the
editor, in both renderers — with the same allowlist a paste goes through: the
browser uses `sanitizeRichText()`, the server templates
`ai.mindconnect.ui.html.RichTextSanitizer`. A stored value that holds a
script, a handler or a `javascript:` link, however it is spelled, is drawn
without them. Still clean what you store: run
`RichTextSanitizer.sanitize(html)` on what a form submits, so the value in
your database is the value on the page.

**`TIME`** is the browser's own time picker: `UiField.time("from", "From",
LocalTime.of(8, 30))` renders `<input type="time">` with the value as `HH:mm`;
`min`, `max` and `step` apply as on a date field; `.minutes(5)`, `.minutes(15)`
sets the step in a readable way. The field then carries a `<datalist>` of
exactly those times — the browser's own picker lists every minute whatever
`step` says, and only the datalist makes it offer the stepped ones — and a
value typed in between — `09:07` at quarter hours — is rounded to
the nearest one, `09:00`, when the field changes, so the form sends what the
picker would have chosen.

## Building one

<Tabs groupId="ui-lang">
<TabItem value="java" label="Java">

```java
// The factories pick the fieldType; the fluent setters do the rest.
UiField.text("name", "Name", null).asRequired().asEditable()
       .placeholder("e.g. Widget").hint("Shown in the product list.");

UiField.textarea("desc", "Description", null).asEditable().submitOnEnter();

UiField.number("price", "Price", 19.0).asEditable().min("0").step("0.01");

UiField.date("launch", "Launch date", "2026-07-06").asEditable()
       .range("2026-01-01", "2026-12-31");

UiField.select("category", "Category", "tools", List.of(
           UiField.Option.of("tools", "Tools"),
           UiField.Option.of("toys",  "Toys"))).asEditable();

UiField.multiselect("tags", "Tags", null, List.of(
           UiField.Option.of("new", "New"),
           UiField.Option.of("sale", "Sale"))).asEditable();

// Every option on screen: radio buttons, checkboxes, a ranked list.
UiField.select("size", "Size", "m", sizes).asEditable().asRadio();
UiField.multiselect("tags", "Tags", List.of("new"), tags).asEditable().asCheckboxes();
UiField.multiselect("fallbacks", "Fallback models", List.of("sonnet", "opus"), models)
       .asEditable().orderable();

UiField.bool("active", "Active", true).asEditable()
       .onChange(UiTrigger.invoke("toggleActive"));

UiField.file("avatar", "Avatar").accept("image/*").multiple()
       .onChange(UiTrigger.upload("/api/avatar"));

UiField.reference("owner", "Owner", "u-42").asEditable();

// Submitted with the form, never shown:
UiField.hidden("orderId", 4711);

// Read-only, and rejected-submit rendering:
UiField.text("sku", "SKU", "WGT-0042");                       // editable = false
UiField.text("name", "Name", "").asEditable().error("Name is required.");
UiField.text("q", "Search", null).asEditable().editableIf(canEdit);
```

</TabItem>
<TabItem value="json" label="JSON">

```json
{ "type": "field", "id": "name", "label": "Name", "fieldType": "TEXT",
  "editable": true, "required": true, "placeholder": "e.g. Widget",
  "hint": "Shown in the product list." }

{ "type": "field", "id": "price", "label": "Price", "fieldType": "NUMBER",
  "editable": true, "value": 19.0, "min": "0", "step": "0.01" }

{ "type": "field", "id": "category", "label": "Category", "fieldType": "SELECT",
  "editable": true, "value": "tools",
  "options": [ { "value": "tools", "label": "Tools" },
               { "value": "toys",  "label": "Toys" } ] }

{ "type": "field", "id": "active", "label": "Active", "fieldType": "BOOLEAN",
  "editable": true, "value": true,
  "onChange": { "behavior": "INVOKE", "handler": "toggleActive" } }

{ "type": "field", "id": "avatar", "label": "Avatar", "fieldType": "FILE",
  "editable": true, "accept": "image/*", "multiple": true,
  "onChange": { "behavior": "UPLOAD", "method": "POST", "url": "/api/avatar" } }

{ "type": "field", "id": "size", "label": "Size", "fieldType": "SELECT",
  "editable": true, "expanded": true, "value": "m",
  "options": [ { "value": "s", "label": "Small" }, { "value": "m", "label": "Medium" } ] }

{ "type": "field", "id": "fallbacks", "label": "Fallback models", "fieldType": "MULTISELECT",
  "editable": true, "expanded": true, "orderable": true, "value": ["sonnet", "opus"],
  "options": [ { "value": "opus", "label": "Claude Opus" },
               { "value": "sonnet", "label": "Claude Sonnet" },
               { "value": "haiku", "label": "Claude Haiku" } ] }

{ "type": "field", "id": "orderId", "fieldType": "HIDDEN", "value": 4711 }

{ "type": "field", "id": "desc", "label": "Description", "fieldType": "TEXTAREA",
  "editable": true, "validationError": "Add at least a short description." }
```

</TabItem>
</Tabs>

## Notes

**`id` is the payload key.** The `name` attribute keeps the model id verbatim,
so `{"name": "Widget", "price": "19.0"}` falls out of a form whose fields are
`name` and `price`. The DOM id of the control is suffixed with `__input` so the
wrapper can keep the canonical id for patch targeting — patch the *field* id,
not the input id.

**`editable` defaults to `false`.** This trips people up: a field built with
`UiField.text(...)` and dropped into a form renders as static text and never
reaches the server. Call `.asEditable()` (or `.editableIf(condition)`) on every
input you actually want filled in. `UiField.file(...)` is the one factory that
sets it for you, and a `HIDDEN` field ignores the flag — it always submits.

**`required` is a marker, not validation.** It adds the asterisk and nothing
else — no `required` attribute, no client-side check. Validate on the server and
send the message back in `validationError`, with a summary in the form's
`formError`.

**`onChange` beats `submitOnChange` for partial updates.** `submitOnChange`
posts the entire form; `onChange` dispatches its own trigger with the form's
values folded in as payload, so one field can drive a `PATCH` (no round-trip) or
an `INVOKE` handler. Both markers can be present — the bus prefers the trigger.

**File fields versus the drop zone.** A `FILE` field is a single inline picker;
pair it with `UiTrigger.upload(url)` on `onChange` to send the files as
`multipart/form-data`. When you want a drop target with a prompt and a hint,
reach for [`upload`](./upload.md) instead.

## See also

- **[`form`](./form.md)** — the container that submits these fields.
- **[`fieldgroup`](./fieldgroup.md)** — a titled `<fieldset>` around a set of fields.
- **[`upload`](./upload.md)** — drag-and-drop alternative to a `FILE` field.
- **[Forms](../forms.md)** — layout, validation and round-trip patterns.
- **[Triggers & actions](../triggers.md)** — what an `onChange` can do.
