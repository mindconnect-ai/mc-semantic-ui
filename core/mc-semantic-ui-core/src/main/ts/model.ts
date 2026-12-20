// ── Primitive enums ─────────────────────────────────────────────────────────

export type FieldType =
    | "TEXT" | "TEXTAREA" | "RICHTEXT" | "NUMBER" | "CURRENCY" | "PERCENT"
    | "DATE" | "DATETIME" | "TIME"
    | "BOOLEAN"
    | "SELECT" | "MULTISELECT"
    | "FILE" | "REFERENCE"
    | "PASSWORD"
    | "HIDDEN";

export type ActionStyle = "PRIMARY" | "SECONDARY" | "DANGER";
export type ActionAppearance = "BUTTON" | "LINK" | "ICON";

// ── Triggers ────────────────────────────────────────────────────────────────
// Mirrors UiTrigger.java. The renderer doesn't dispatch triggers itself; it
// just serialises them into data-trigger attributes for the central click
// dispatcher to pick up.

// Mirrors UiTrigger.Behavior. Extension apps can register additional
// behaviours on the SuiEventBus, so this string union is widened on the
// trigger object itself — see {@link UiTrigger#behavior}.
export type TriggerBehavior =
    | "APPLY_RESPONSE" | "STREAM" | "DOWNLOAD" | "OPEN_IN_TAB" | "INVOKE" | "PATCH" | "UPLOAD";

export interface UiTrigger {
    /**
     * What the client does with the response. Apps may add custom values
     * (registered via {@code SuiEventBus.registerBehavior}); the union here
     * is intentionally open via the {@code string} fallback.
     */
    behavior?: TriggerBehavior | (string & {});
    method?: string;
    url?: string;
    /** ID of a UiForm-like node whose field values are collected as the JSON body. */
    payload?: string;
    /**
     * Name of a client-side handler registered via
     * {@code SuiEventBus.registerClientHandler}. Only meaningful with
     * {@code behavior: "INVOKE"} — the bus calls the named function instead
     * of fetching a URL, and applies whatever {@code UiPage} / {@code UiPatch}
     * it returns. Lets a screen run entirely in the browser, no backend.
     */
    handler?: string;
    /**
     * An inline {@link UiPatch} applied directly when the trigger fires.
     * Only meaningful with {@code behavior: "PATCH"} — no server call, no JS
     * handler: the patch is baked into the trigger at render time and the bus
     * just applies it. Ideal for static, known-ahead UI logic — e.g. a list
     * row whose click fills a detail panel, or a button that opens a fixed
     * dialog — with zero round-trip.
     */
    patch?: UiPatch;
}

// ── Common base ─────────────────────────────────────────────────────────────

export interface UiNodeBase {
    id: string;
    title?: string;
    cssClass?: string;
    /**
     * Visibility; omitted = visible. Serialized for typed consumers — the web
     * renderers never read it, because the server already merges the state
     * into `cssClass` (`sui-hidden` / `sui-blank`).
     */
    display?: "HIDDEN" | "BLANK";
    /**
     * DOM event triggers, inherited by every node type. `onClick` is also the
     * no-JS contract for an action (the server renders a real anchor/form).
     * The nearest handler wins: a button inside a clickable container keeps
     * its own click.
     */
    onClick?: UiTrigger;
    onDblClick?: UiTrigger;
    /** Pointer enters; moves between the node's own children don't re-fire. */
    onHover?: UiTrigger;
    onLeave?: UiTrigger;
    onChange?: UiTrigger;
    onInput?: UiTrigger;
}

// ── Leaf shapes (not top-level nodes) ───────────────────────────────────────

/**
 * One entry of the list a field offers behind its `suggestTrigger`: `value`
 * is what a pick writes into the field ("/compress"), `label` what the list
 * shows (the value when absent), `description` a second line, `group` the
 * heading it stands under.
 */
export interface UiSuggestion {
    value: string;
    label?: string;
    description?: string;
    group?: string;
}

export interface UiField {
    type: "field";
    cssClass?: string;
    /** Inherited from UiNode: a label the container may show. */
    title?: string;
    /** Inherited from UiNode. Omitted = visible; see UiNodeBase.display. */
    display?: "HIDDEN" | "BLANK";
    id: string;
    label: string;
    /** Semantic input kind: TEXT / SELECT / DATE / … Renamed from {@code type}
     *  so it stops clashing with the polymorphic UiNode discriminator. */
    fieldType: FieldType;
    value?: unknown;
    editable?: boolean;
    required?: boolean;
    placeholder?: string;
    hint?: string;
    /**
     * Leading icon token shown inside the input, before the value (e.g.
     * `"search"` on a filter box, `"calendar"` on a date field). Decorative.
     * See {@link UiIcon}.
     */
    icon?: string;
    validationError?: string;
    /** Action rendered on the control's row, right of the input (editable fields). */
    trailing?: UiAction;
    options?: Array<{ value: string; label: string }>;
    /**
     * Only for SELECT / MULTISELECT: every option shown at once — radio buttons
     * for SELECT, checkboxes for MULTISELECT. Presentation only; the submitted
     * value keeps its shape.
     */
    expanded?: boolean;
    /**
     * Only for an expanded MULTISELECT: checked options come first with
     * move-up/down buttons, and the value is submitted in the order shown.
     * Order and checked state follow renderers/choices.ts.
     */
    orderable?: boolean;
    /**
     * Only for RICHTEXT: the height of the whole editor, toolbar included — a
     * CSS length (`"320px"`, `"40vh"`). The toolbar stays, the text scrolls.
     * Absent: the editor grows with its content.
     */
    editorHeight?: string;
    /**
     * Only for RICHTEXT: fill the height of the flex parent (a dialog body),
     * toolbar fixed, text scrolling. Absent when false.
     */
    fill?: boolean;
    /**
     * Suggestions while typing: `GET <suggest.url>?q=<token>` answers a JSON
     * array of `{ value, label?, detail? }`, offered in a dropdown under the
     * field. TEXT / TEXTAREA write the pick over the token under the caret;
     * a SELECT becomes a searchable dropdown, a MULTISELECT a row of chips.
     */
    suggest?: UiTrigger;
    /** TEXT / TEXTAREA: what separates entries ("," for recipients); absent = the whole value is one entry. */
    suggestSeparator?: string;
    /** Characters the token needs before suggestions are asked for; absent = 1. */
    suggestMinChars?: number;
    /** Pause after typing before they are asked for, in ms; absent = 200. */
    suggestDebounceMs?: number;
    /**
     * TEXT / TEXTAREA: the character that opens the `suggestions` list while
     * the text starts with it and the caret is in that first word ("/").
     */
    suggestTrigger?: string;
    /** The entries offered behind `suggestTrigger`, filtered in the browser as the user types. */
    suggestions?: UiSuggestion[];
    /**
     * Only meaningful for {@code TEXTAREA}: when true, pressing Enter
     * inside the textarea submits the surrounding form; Shift+Enter
     * still inserts a newline. Used for chat-style inputs.
     */
    submitOnEnter?: boolean;
    /**
     * When true, any value change (typing in a text input, picking a select
     * option, toggling a checkbox) immediately submits the surrounding form.
     * Used for "instant" controls like a theme picker dropdown where the
     * user's selection IS the action — no separate Save button needed.
     */
    submitOnChange?: boolean;
    /** Only for {@code FILE}: HTML `accept` filter (e.g. `"image/*"`). */
    accept?: string;
    /** Only for {@code FILE}: allow selecting more than one file. */
    multiple?: boolean;
    /** Lower bound for DATE/DATETIME/NUMBER/CURRENCY/PERCENT. */
    min?: string;
    /** Upper bound for the same numeric/date types. */
    max?: string;
    /** Step granularity, e.g. "0.01" for currency. */
    step?: string;
    /**
     * DOM event triggers, inherited by every node type. `onClick` is also the
     * no-JS contract for an action (the server renders a real anchor/form).
     * The nearest handler wins: a button inside a clickable container keeps
     * its own click.
     */
    onClick?: UiTrigger;
    onDblClick?: UiTrigger;
    /** Pointer enters; moves between the node's own children don't re-fire. */
    onHover?: UiTrigger;
    onLeave?: UiTrigger;
    onChange?: UiTrigger;
    onInput?: UiTrigger;
}

/** What every button has — {@link UiAction} and {@link UiActionMenu} alike. Mirrors UiAction.java. */
export interface UiActionBase {
    cssClass?: string;
    /** Inherited from UiNode: a label the container may show. */
    title?: string;
    /** Inherited from UiNode. Omitted = visible; see UiNodeBase.display. */
    display?: "HIDDEN" | "BLANK";
    id: string;
    label: string;
    style?: ActionStyle;
    appearance?: ActionAppearance;
    enabled?: boolean;
    disabledReason?: string;
    confirm?: string;
    /**
     * Leading icon token (e.g. `"save"`, `"delete"`). Rendered before the
     * label for BUTTON/LINK; for `appearance: "ICON"` it IS the button and
     * the label becomes the accessible name. See {@link UiIcon}.
     */
    icon?: string;
    /**
     * Force the busy/loading state declaratively — renders with the
     * `is-loading` spinner and disabled. Use this when the server drives the
     * state (push `loading:true` via a patch, then replace with the result).
     * The event bus already toggles the same class automatically for the
     * duration of a click's own request, so you don't set this for that case.
     */
    loading?: boolean;
    /**
     * DOM event triggers, inherited by every node type. `onClick` is also the
     * no-JS contract for an action (the server renders a real anchor/form).
     * The nearest handler wins: a button inside a clickable container keeps
     * its own click.
     */
    onClick?: UiTrigger;
    onDblClick?: UiTrigger;
    /** Pointer enters; moves between the node's own children don't re-fire. */
    onHover?: UiTrigger;
    onLeave?: UiTrigger;
    onChange?: UiTrigger;
    onInput?: UiTrigger;
}

export interface UiAction extends UiActionBase {
    type: "action";
}

/**
 * A button that opens a menu, placed wherever an action goes — chiefly in a
 * form's button bar (mirrors UiActionMenu.java). Looks like the other buttons
 * (style, icon, label) with a caret; opens like a {@link UiMenuButton}. Its
 * own `onClick` is unused: the entries act. An entry whose trigger names the
 * form as payload — or, in a form's button bar, names nothing — sends the
 * form's fields.
 */
export interface UiActionMenu extends UiActionBase {
    type: "action-menu";
    items: UiMenuItem[];
}

/** Anything that can stand in a button bar. */
export type UiAnyAction = UiAction | UiActionMenu;

export interface UiLink {
    type: "link";
    /** Inherited from UiNode: a label the container may show. */
    title?: string;
    /** Inherited from UiNode. Omitted = visible; see UiNodeBase.display. */
    display?: "HIDDEN" | "BLANK";
    /** Optional DOM id — matches the Java UiNode.id field for editor selection. */
    id?: string;
    rel?: string;
    href: string;
    label: string;
    cssClass?: string;
    external?: boolean;
    /** Leading icon token rendered before the label. See {@link UiIcon}. */
    icon?: string;
    /**
     * DOM event triggers, inherited by every node type. `onClick` is also the
     * no-JS contract for an action (the server renders a real anchor/form).
     * The nearest handler wins: a button inside a clickable container keeps
     * its own click.
     */
    onClick?: UiTrigger;
    onDblClick?: UiTrigger;
    /** Pointer enters; moves between the node's own children don't re-fire. */
    onHover?: UiTrigger;
    onLeave?: UiTrigger;
    onChange?: UiTrigger;
    onInput?: UiTrigger;
}

/**
 * One row of a list. A node like any other — `type: "item"` — so a patch can
 * name it: REMOVE takes the row out, REPLACE swaps it for another item, MERGE
 * changes a field of it. Rendered by the list it sits in, never on its own.
 */
export interface UiListItem extends UiNodeBase {
    type: "item";
    label: string;
    /** Optional rich label: rendered as the item header instead of the plain `label` text. */
    labelNode?: UiNode;
    /** Leading icon token rendered before the label. See {@link UiIcon}. */
    icon?: string;
    description?: string;
    href?: string;
    content?: UiNode;
    collapseSummary?: string;
    collapseOpen?: boolean;
    /**
     * Shorthand for a `collapseSummaryNode` that is a text with this id and
     * `collapseSummary` as its text — the renderer builds that node, so the
     * summary is something a patch can name.
     */
    collapseSummaryId?: string;
    /** The summary as a node of its own, rendered inside the `<summary>` instead of `collapseSummary`. */
    collapseSummaryNode?: UiNode;
    /** When true the open/closed state is client-owned; renders collapsed + data-sui-client-collapse. */
    collapseClientControlled?: boolean;
    actions?: UiAnyAction[];
}

/**
 * Column descriptor for {@link UiTable}. Carries a UiNode discriminator so the
 * editor can address columns as first-class tree items. The {@code dataKey}
 * is the lookup into row data; when absent the renderer falls back to the
 * column's {@code id} (which is the common case).
 */
export interface UiTableColumn {
    type: "column";
    /** Inherited from UiNode: a label the container may show. */
    title?: string;
    /** Inherited from UiNode. Omitted = visible; see UiNodeBase.display. */
    display?: "HIDDEN" | "BLANK";
    id: string;
    label?: string;
    dataKey?: string;
    cssClass?: string;
    /**
     * Renders the header as a clickable sort control. The table's
     * {@link UiTable.sortTrigger} decides whether the server re-sorts
     * ({@code {column}} / {@code {direction}} substituted per header) or the
     * browser reorders the rows it already has.
     */
    sortable?: boolean;
    /**
     * Per-cell render template. Cloned per row, with {@code {dataKey}}
     * substitutions applied recursively to every string field of every
     * descendant node. Substitution context is the row's data map plus the
     * special key {@code id} (= row.id). Unknown keys are left as-is.
     *
     * <p>DOM ids inside the cloned subtree get a per-row suffix so HTML
     * id uniqueness holds: {@code <template-id>__<row-id>}.
     */
    cellTemplate?: UiNode;
    /**
     * DOM event triggers, inherited by every node type. `onClick` is also the
     * no-JS contract for an action (the server renders a real anchor/form).
     * The nearest handler wins: a button inside a clickable container keeps
     * its own click.
     */
    onClick?: UiTrigger;
    onDblClick?: UiTrigger;
    /** Pointer enters; moves between the node's own children don't re-fire. */
    onHover?: UiTrigger;
    onLeave?: UiTrigger;
    onChange?: UiTrigger;
    onInput?: UiTrigger;
}

/** Bare text node. Used inside cellTemplate or anywhere a label belongs. */
export interface UiText {
    type: "text";
    /** Inherited from UiNode: a label the container may show. */
    title?: string;
    /** Inherited from UiNode. Omitted = visible; see UiNodeBase.display. */
    display?: "HIDDEN" | "BLANK";
    id?: string;
    text?: string;
    cssClass?: string;
    /**
     * DOM event triggers, inherited by every node type. `onClick` is also the
     * no-JS contract for an action (the server renders a real anchor/form).
     * The nearest handler wins: a button inside a clickable container keeps
     * its own click.
     */
    onClick?: UiTrigger;
    onDblClick?: UiTrigger;
    /** Pointer enters; moves between the node's own children don't re-fire. */
    onHover?: UiTrigger;
    onLeave?: UiTrigger;
    onChange?: UiTrigger;
    onInput?: UiTrigger;
}

/**
 * Standalone icon node — an icon anywhere a {@code UiNode} is accepted (a
 * {@code UiStack} child, a tree/list `labelNode`, a table `cellTemplate`).
 * The convenience `icon` string on {@code UiAction}/{@code UiField}/… covers
 * the common leading-icon case; this node covers free placement.
 *
 * <p>{@code name} is a stable semantic token (`"success"`, `"delete"`) or a
 * raw library id present in the sprite. Resolution is swappable — see
 * `renderers/icon.ts` / {@code IconResolver}. Colour follows
 * {@code currentColor}; size follows the surrounding font (1em). A
 * {@code title} makes it accessible (otherwise it is decorative).
 */
export interface UiIcon {
    type: "icon";
    onClick?: UiTrigger;
    onDblClick?: UiTrigger;
    onHover?: UiTrigger;
    onLeave?: UiTrigger;
    onChange?: UiTrigger;
    onInput?: UiTrigger;
    /** Inherited from UiNode. Omitted = visible; see UiNodeBase.display. */
    display?: "HIDDEN" | "BLANK";
    id?: string;
    /** Icon token: semantic alias (`"delete"`) or raw sprite id (`"trash-2"`). */
    name: string;
    /** Accessible label; when absent the icon is decorative (aria-hidden). */
    title?: string;
    cssClass?: string;
}

/**
 * A busy indicator — a spinning glyph, optionally with a label. Use it as a
 * declarative placeholder while content loads, then replace it via a patch.
 * Distinct from the transient `is-loading` feedback the event bus paints on the
 * clicked control automatically (that one needs no node). Mirrors UiSpinner.java.
 */
export interface UiSpinner {
    type: "spinner";
    /** Inherited from UiNode. Omitted = visible; see UiNodeBase.display. */
    display?: "HIDDEN" | "BLANK";
    id?: string;
    /** Glyph size. Defaults to `"MD"`. */
    size?: "SM" | "MD" | "LG";
    /** Optional visible text next to the glyph (e.g. `"Loading…"`). */
    label?: string;
    /** Accessible label (role="status"). */
    title?: string;
    cssClass?: string;
    /**
     * DOM event triggers, inherited by every node type. `onClick` is also the
     * no-JS contract for an action (the server renders a real anchor/form).
     * The nearest handler wins: a button inside a clickable container keeps
     * its own click.
     */
    onClick?: UiTrigger;
    onDblClick?: UiTrigger;
    /** Pointer enters; moves between the node's own children don't re-fire. */
    onHover?: UiTrigger;
    onLeave?: UiTrigger;
    onChange?: UiTrigger;
    onInput?: UiTrigger;
}

/**
 * A progress indicator — a horizontal bar or a circular ring. Set `value`
 * (against `max`, default 100) for determinate progress; leave `value`
 * undefined for an indeterminate (looping) animation. `status` tints the fill.
 * Mirrors UiProgress.java.
 */
export interface UiProgress {
    type: "progress";
    /** Inherited from UiNode. Omitted = visible; see UiNodeBase.display. */
    display?: "HIDDEN" | "BLANK";
    id?: string;
    /** Current progress; undefined renders an indeterminate animation. */
    value?: number;
    /** Upper bound for `value`. Defaults to 100. */
    max?: number;
    /** Bar (default) or circular ring. */
    variant?: "BAR" | "CIRCLE";
    /** Colour intent of the fill. Defaults to `"NORMAL"`. */
    status?: "NORMAL" | "SUCCESS" | "WARNING" | "ERROR";
    /** Whether to show the `NN%` text. Defaults to true. */
    showValue?: boolean;
    title?: string;
    cssClass?: string;
    /**
     * DOM event triggers, inherited by every node type. `onClick` is also the
     * no-JS contract for an action (the server renders a real anchor/form).
     * The nearest handler wins: a button inside a clickable container keeps
     * its own click.
     */
    onClick?: UiTrigger;
    onDblClick?: UiTrigger;
    /** Pointer enters; moves between the node's own children don't re-fire. */
    onHover?: UiTrigger;
    onLeave?: UiTrigger;
    onChange?: UiTrigger;
    onInput?: UiTrigger;
}

/**
 * One row of a {@link UiTable}. The cell values live in {@code data} keyed
 * by {@link UiTableColumn#dataKey} (or {@code id} as fallback). Inherits
 * UiNode-style id so {@code selectedRowId} on the table can target it.
 */
export interface UiTableRow {
    type: "row";
    /** Inherited from UiNode: a label the container may show. */
    title?: string;
    /** Inherited from UiNode. Omitted = visible; see UiNodeBase.display. */
    display?: "HIDDEN" | "BLANK";
    id?: string;
    data?: Record<string, unknown>;
    /**
     * Column key → a node this row shows in that cell instead of its value
     * (a field, buttons). Wins over the value and the column's cellTemplate,
     * for this row only; rendered as it is.
     */
    cells?: Record<string, UiNode> | null;
    cssClass?: string;
    /**
     * DOM event triggers, inherited by every node type. `onClick` is also the
     * no-JS contract for an action (the server renders a real anchor/form).
     * The nearest handler wins: a button inside a clickable container keeps
     * its own click.
     */
    onClick?: UiTrigger;
    onDblClick?: UiTrigger;
    /** Pointer enters; moves between the node's own children don't re-fire. */
    onHover?: UiTrigger;
    onLeave?: UiTrigger;
    onChange?: UiTrigger;
    onInput?: UiTrigger;
}

export interface Pagination {
    page: number;
    size: number;
    total: number;
    /**
     * Trigger template fired when the user clicks a page button. The
     * literal {@code {page}} in the trigger's {@code url} is substituted
     * with the target page number at render time. Optional — without it,
     * pagination renders as static informational text.
     */
    pageTrigger?: UiTrigger;
}

// ── Top-level UiNode subtypes ───────────────────────────────────────────────

export interface UiForm extends UiNodeBase {
    type: "form";
    /** Icon token shown before the title, as on a table or a list. */
    icon?: string;
    fields: UiField[];
    actions?: UiAnyAction[];
    /**
     * What the button bar does when its buttons do not fit one row: `WRAP`
     * (default) onto another line, or `MENU` — one row, the rest in a
     * trailing "⋯" dropdown (the shared overflow behaviour).
     */
    actionsOverflow?: "WRAP" | "MENU";
    links?: UiLink[];
    /**
     * Optional rich body rendered inside the `<form>` after {@link fields}.
     * Any node — a {@link UiStack} for columns, a {@link UiSection} for tabs,
     * nested groups. The payload is collected by walking every named control
     * in the `<form>` element, so the whole form still submits as one object
     * regardless of layout (and across inactive, merely-hidden tabs). Put the
     * inputs as standalone {@link UiField} nodes inside the content.
     */
    content?: UiNode[];
    /**
     * Form-level error banner, shown above the fields. For cross-field or
     * general errors ("Please fix the errors below", "Save failed") that don't
     * belong to a single field — per-field errors go on {@link UiField#validationError}.
     */
    formError?: string;
    /**
     * When true, the EventBus skips its submit-interception so the browser
     * does a native full-page navigation. Used for state changes whose
     * effect lives outside #sui-root (theme stylesheet swap, SSR/SPA mode
     * switch).
     */
    reloadOnSubmit?: boolean;
}

export interface UiDetail extends UiNodeBase {
    type: "detail";
    /** Icon token shown before the title, as on a table or a list. */
    icon?: string;
    fields: UiField[];
    actions?: UiAnyAction[];
    /**
     * What the button bar does when its buttons do not fit one row: `WRAP`
     * (default) onto another line, or `MENU` — one row, the rest in a
     * trailing "⋯" dropdown (the shared overflow behaviour).
     */
    actionsOverflow?: "WRAP" | "MENU";
    links?: UiLink[];
}

export interface UiTable extends UiNodeBase {
    type: "table";
    columns: UiTableColumn[];
    rows: UiTableRow[];
    pagination?: Pagination;
    actions?: UiAnyAction[];
    /**
     * What the button bar does when its buttons do not fit one row: `WRAP`
     * (default) onto another line, or `MENU` — one row, the rest in a
     * trailing "⋯" dropdown (the shared overflow behaviour).
     */
    actionsOverflow?: "WRAP" | "MENU";
    rowActions?: UiAction[];
    /** Optional node rendered in the header row between title and actions. */
    headerExtra?: UiNode;
    /** Leading icon token rendered in the header before the title. */
    icon?: string;
    /** Highlights a single row visually; orthogonal to selectMode. */
    selectedRowId?: string;
    /**
     * Row-selection behaviour. {@code NONE} (default) = no selection column.
     * {@code SINGLE} prepends a radio column; {@code MULTI} prepends a
     * checkbox column. Selection inputs all share
     * {@code name="<table.id>__selection"} so the surrounding form submits
     * the chosen row id(s) under that key.
     */
    selectMode?: "NONE" | "SINGLE" | "MULTI";
    /** Pre-selected row ids — pre-checks the radio/checkbox at render time. */
    selectedRowIds?: string[];
    /**
     * When true the table collapses to stacked cards on a narrow screen (header
     * hidden; each row a block of `Column: value` lines via per-cell
     * `data-label`). Wide screens keep the normal table.
     */
    stackOnMobile?: boolean;
    /**
     * Trigger template fired when a sortable header is clicked. `{column}`
     * and `{direction}` in its `url` are substituted per header, so the
     * server re-sorts and returns the page — the same shape as
     * {@link Pagination.pageTrigger}. Without it, sortable columns reorder
     * the rows already in the DOM, client-side.
     */
    sortTrigger?: UiTrigger;
    /** `dataKey` (or column id) the table is currently sorted by. */
    sortColumn?: string;
    /** Direction of {@link sortColumn}; defaults to `ASC`. */
    sortDirection?: "ASC" | "DESC";
    /**
     * CSS length capping the scrollable row area (`"420px"`, `"60vh"`). The
     * rows scroll inside the table while the header row stays pinned.
     */
    maxHeight?: string;
}

/**
 * Application frame: header on top, menu beside the content. The renderer
 * wires the header's burger to the menu's id and suppresses the menu's own
 * toggle, and emits the `sui-shell*` containers whose layout rules live in
 * sui.css — so a shell needs no layout CSS of its own.
 */
export interface UiAppShell extends UiNodeBase {
    type: "app-shell";
    header?: UiHeader;
    menu?: UiMenu;
    /** The page. Rendered into `<shell-id>-content`, so a patch can swap it alone. */
    content?: UiNode;
    /** Optional bar across the bottom, outside the scrolling content area. */
    footer?: UiNode;
    /**
     * Fill the viewport height (default `true`) — sidebar to the bottom of the
     * window, content scrolling inside. Set `false` when the shell is embedded
     * in a larger page and should take only its container's height.
     */
    fillViewport?: boolean;
}

export interface UiList extends UiNodeBase {
    type: "list";
    items: UiListItem[];
    pagination?: Pagination;
    actions?: UiAnyAction[];
    /**
     * What the button bar does when its buttons do not fit one row: `WRAP`
     * (default) onto another line, or `MENU` — one row, the rest in a
     * trailing "⋯" dropdown (the shared overflow behaviour).
     */
    actionsOverflow?: "WRAP" | "MENU";
    /** Optional node rendered in the header row between title and actions. */
    headerExtra?: UiNode;
    /** Leading icon token rendered in the header before the title. */
    icon?: string;
}

/**
 * One node of a {@link UiTree}. Recursive: a node with {@code children} (or
 * {@code content}) is expandable and renders as a native {@code <details>};
 * a node with neither is a leaf. Mirrors {@code UiTreeNode.java}.
 *
 * <p>A full {@code UiNode} (type {@code "tree-node"}), so each tree row is
 * individually patch-addressable: {@code REPLACE} its id to re-render one
 * row, {@code REMOVE} its id to drop it from the tree.
 */
export interface UiTreeNode extends UiNodeBase {
    type: "tree-node";
    label?: string;
    /** Optional rich label rendered instead of the plain `label` text. */
    labelNode?: UiNode;
    /** Optional leading icon/emoji shown before the label. */
    icon?: string;
    onClick?: UiTrigger;
    /** Optional rich body rendered inside the node (above its children) when expanded. */
    content?: UiNode;
    children?: UiTreeNode[];
    /** Initial expanded state; user toggles override it thereafter (client-controlled). */
    open?: boolean;
    /** Renders the row with a selected/highlighted style. */
    selected?: boolean;
}

export interface UiTree extends UiNodeBase {
    type: "tree";
    nodes: UiTreeNode[];
}

/**
 * One entry in a {@link UiMenu} — a leaf link or a nesting group. A full
 * `UiNode` (type `"menu-item"`), so a patch can REPLACE a single entry (flip
 * `selected`, swap a label) without re-rendering the menu. Mirrors
 * UiMenuItem.java.
 *
 * A menu item *is an* action: it carries the same clickable behaviour as
 * {@link UiAction} — `onClick`, `confirm`, `icon`, `label`, `enabled` /
 * `disabledReason` — plus the menu-specific fields below.
 */
export interface UiMenuItem extends UiNodeBase {
    type: "menu-item";
    style?: ActionStyle;
    appearance?: ActionAppearance;
    loading?: boolean;
    label?: string;
    /** Leading icon token — the only visible affordance in the rail. See {@link UiIcon}. */
    icon?: string;
    /** Navigation target for a leaf; the no-JS fallback when `onClick` is set. */
    href?: string;
    /** Optional click behaviour dispatched via the bus (else plain navigation). */
    onClick?: UiTrigger;
    /** Confirm-dialog text shown before `onClick` fires (as on {@link UiAction}). */
    confirm?: string;
    /** When false, the item is rendered disabled and does not dispatch. */
    enabled?: boolean;
    /** Tooltip explaining why the item is disabled. */
    disabledReason?: string;
    /** Highlights the current item as active. */
    selected?: boolean;
    /** Trailing badge (a count or short status); shrinks to a dot in the rail. */
    badge?: string;
    /** When true (and the item has children), the group renders initially open. */
    open?: boolean;
    /** Destructive action — rendered in the danger colour (mainly in a menu-button). */
    danger?: boolean;
    /** Non-interactive separator line; other fields ignored (mainly in a menu-button). */
    divider?: boolean;
    /** Non-interactive heading showing `label` over the entries that follow (in a menu popover). */
    heading?: boolean;
    /** Nested entries; when present this item is a collapsible / fly-out group. */
    children?: UiMenuItem[];
}

/**
 * A button that opens a floating dropdown / context menu of {@link UiMenuItem}s
 * anchored to itself. Transient (opens on click, closes on outside-click /
 * Escape / item pick), placeable anywhere — including as a {@link UiTreeNode}'s
 * `labelNode` to give a row its own context menu. Mirrors UiMenuButton.java.
 */
export interface UiMenuButton extends UiNodeBase {
    type: "menu-button";
    items: UiMenuItem[];
    /** Trigger glyph token. Defaults to `"more"` (a vertical "⋮"). */
    icon?: string;
    /** Optional trigger text; when set the trigger renders as a labelled button. */
    label?: string;
    /** Trigger look. When unset: `"BUTTON"` if `label` is set, else `"ICON"`. */
    variant?: "ICON" | "BUTTON";
    /** Which edge the popover aligns to. Defaults to `"END"` (right-aligned). */
    align?: "START" | "END";
}

/**
 * A vertical navigation menu (the collapsible admin sidebar). Toggles between
 * EXPANDED (icon + label), RAIL (icon-only, groups as hover fly-outs) and
 * HIDDEN (off-canvas) via a hamburger. `state` is the initial state; the SPA
 * bus cycles + persists it client-side, and a server can drive it by patching.
 * Mirrors UiMenu.java.
 */
export interface UiMenu extends UiNodeBase {
    type: "menu";
    items: UiMenuItem[];
    /** Initial display state. Defaults to `"EXPANDED"`. */
    state?: "EXPANDED" | "RAIL" | "HIDDEN";
    /**
     * `"PUSH"` (default) — the menu takes layout space and content reflows as
     * it collapses; `"OVERLAY"` — a drawer floating over the content with a
     * backdrop; `"RESPONSIVE"` — push on a wide screen (hamburger toggles
     * expanded ⇄ rail), an overlay drawer on a narrow one (closed by default).
     * Overlay/responsive need a `position:relative` container; pair with a
     * header hamburger.
     */
    mode?: "PUSH" | "OVERLAY" | "RESPONSIVE";
    /**
     * Which edge the menu sits on — sets the border edge, the direction rail
     * fly-outs/tooltips open, and the way an overlay drawer slides out. Defaults
     * to `"LEFT"`. For a PUSH menu, also order it accordingly in the stack.
     */
    side?: "LEFT" | "RIGHT";
    /** Whether to render the hamburger toggle. Defaults to true. */
    toggle?: boolean;
    /**
     * The glyph on that toggle. Defaults to `"menu"`. A menu that folds to a
     * rail beside its content is not the same gesture as a drawer over it,
     * and `"panel-left-close"` says so where three stacked lines do not.
     */
    toggleIcon?: string;
}

/**
 * Plain composition container — children rendered one after another with no
 * chrome of its own. Parity with {@code UiStack.java}.
 */
export interface UiScrollPane extends UiNodeBase {
    type: "scrollpane";
    /** The scrolled content. Any node; usually a list or stack. */
    content?: UiNode;
    /** CSS length capping the pane's height; absent = fill the flex parent. */
    maxHeight?: string;
    /** Live-feed mode: stick to the newest content + jump-to-latest arrow. */
    stickToLatest?: boolean;
}

export interface UiIFrame extends UiNodeBase {
    type: "iframe";
    /** The embedded page's URL. */
    src?: string;
    /** CSS length capping the frame's height; absent = fill the flex parent. */
    height?: string;
    /** Optional sandbox attribute value; absent = no sandbox (same-origin embeds), `""` = the strictest sandbox. */
    sandbox?: string;
}

export interface UiStack extends UiNodeBase {
    type: "stack";
    children: UiNode[];
    /** Defaults to vertical when unset. */
    direction?: "VERTICAL" | "HORIZONTAL";
    /** CSS gap between children in pixels; falls back to a token default. */
    gap?: number;
}

/**
 * One tab inside a {@link UiSection}. A UiNode in its own right (carries its
 * own {@code id}/{@code title}/{@code cssClass}) so the editor can address
 * it like any other tree item. {@code href} (optional) turns the tab into
 * a real navigation link — clicking it switches the URL rather than
 * swapping a hidden panel into view.
 */
export interface UiSectionEntry extends UiNodeBase {
    type: "section-entry";
    /**
     * Whether clicking the tab also switches to its panel. Default `true`.
     * `false` lets `onClick` decide: the trigger fires, the panel stays put,
     * and the handler selects a tab by patching the section's `initialSection`.
     */
    selectOnClick?: boolean;
    content: UiNode;
    href?: string;
    /** Leading icon token shown before the tab label. See {@link UiIcon}. */
    icon?: string;
    /** Trigger fired on tab click, in addition to activating the panel (e.g. lazy-load). */
    onClick?: UiTrigger;
}

export interface UiSection extends UiNodeBase {
    type: "section";
    /** Icon token shown before the title, as on a table, list, detail or form. */
    icon?: string;
    sections: UiSectionEntry[];
    initialSection?: string;
    collapseSummary?: string;
    collapseOpen?: boolean;
    /**
     * Tab-bar overflow: `"WRAP"` (default) lets tabs flow onto more rows;
     * `"MENU"` keeps one row and collapses the tabs that don't fit into a
     * trailing "⋯ More" dropdown (needs the SPA; falls back to wrapping
     * without JS).
     */
    tabOverflow?: "WRAP" | "MENU";
}

/**
 * Page-level chrome: brand on the left, optional extras + user widget on
 * the right. Parity with {@code UiHeader.java} / {@code header.hbs}.
 */
export interface UiHeader extends UiNodeBase {
    type: "header";
    brand: string;
    brandHref?: string;
    /** Optional logo image URL rendered to the left of the brand text. */
    brandLogo?: string;
    user?: UiHeaderUser;
    /** Extra widgets rendered between brand and user widget (e.g. theme picker). */
    extras?: UiNode[];
    /**
     * What happens to `extras` that don't fit: `"WRAP"` (default) grows the
     * header onto a second line; `"MENU"` keeps one row and collapses the
     * rest into a trailing "⋯" dropdown (needs `wireHeaderOverflow()`).
     */
    extrasOverflow?: "WRAP" | "MENU";
    /**
     * Id of a {@link UiMenu} this header controls. When set, a leading
     * hamburger is rendered that toggles that menu (same `data-menu-toggle`
     * hook as the menu's own). Moves the burger into the top bar.
     */
    menuToggle?: string;
}

export interface UiHeaderUser {
    name: string;
    initials: string;
    profileHref?: string;
}

/**
 * Drag-and-drop file-upload area. Renders a drop zone with a browse button and
 * a hidden `<input type="file">`. When files are dropped or picked, the bus
 * fires {@link UiUpload#onUpload}: an `UPLOAD` trigger POSTs them as
 * multipart/form-data; an `INVOKE` trigger hands the `File[]` to a client
 * handler (via {@code ctx.files}) for a backend-free preview. Mirrors
 * {@code UiUpload.java}.
 */
export interface UiUpload extends UiNodeBase {
    type: "upload";
    label?: string;
    hint?: string;
    /** Multipart field name; defaults to the node id. */
    name?: string;
    /** HTML `accept` filter (e.g. `"image/*"` or `".pdf,.docx"`). */
    accept?: string;
    multiple?: boolean;
    /** Browse-button label; defaults to "Browse…". */
    buttonLabel?: string;
    /** Drop-zone prompt; defaults to "Drag files here or". */
    dropText?: string;
    onUpload?: UiTrigger;
}

/**
 * A titled group of related fields, rendered as a `<fieldset><legend>`. The
 * body holds any node (usually {@link UiField}s). Transparent to submission —
 * the fields inside still ride along in the single form payload. Mirrors
 * {@code UiFieldGroup.java}.
 */
export interface UiFieldGroup extends UiNodeBase {
    type: "fieldgroup";
    hint?: string;
    content?: UiNode[];
}

export type UiNode =
    | UiForm
    | UiFieldGroup
    | UiDetail
    | UiTable
    | UiList
    | UiListItem
    | UiTree
    | UiTreeNode
    | UiMenu
    | UiMenuItem
    | UiMenuButton
    | UiSection
    | UiStack
    | UiHeader
    | UiText
    | UiIcon
    | UiSpinner
    | UiProgress
    | UiLink
    | UiAction
    | UiActionMenu
    | UiField
    | UiDialog
    | UiDrawer
    | UiDrawerGroup
    | UiUpload;

/**
 * A plugin's node, with a type set by hand (mirrors {@code UiCustom.java}):
 * the standard fields every node has, plus whatever properties the plugin
 * sends, flat. The renderer a plugin registers for the type receives it as
 * sent:
 *
 * ```ts
 * type ChatWidget = UiCustom<"chat-widget", { session: string; api: string }>;
 * renderer.register<ChatWidget>("chat-widget", node => `<div id="${node.id}">${node.session}</div>`);
 * ```
 *
 * Not a member of the {@link UiNode} union — its `type` is any string, which
 * would take the union's narrowing by `type` away from every core renderer.
 * Without a registered renderer it shows as a placeholder,
 * `<div class="sui-custom-missing" data-type="…">`.
 */
export type UiCustom<T extends string = string, P extends object = Record<string, unknown>> =
    Omit<UiNodeBase, "id"> & { type: T; id?: string } & P;

/** A core node or a plugin's. */
export type UiAnyNode = UiNode | UiCustom;

/**
 * A panel that slides in from an edge and can be minimized to a handle
 * (mirrors UiDrawer.java). Minimizing and opening again happen in the browser
 * and never redraw `content`. `state` absent means "as it is": a new drawer
 * opens, a replaced one keeps what the user made of it.
 */
export interface UiDrawer extends UiNodeBase {
    type: "drawer";
    content?: UiNode | { type: string };
    icon?: string;
    /** Short count or status on the handle. */
    badge?: string;
    /** Where it slides in from. Default `"RIGHT"`. */
    edge?: "TOP" | "BOTTOM" | "LEFT" | "RIGHT";
    state?: "OPEN" | "MINIMIZED" | "CLOSED";
    /** Height for TOP/BOTTOM, width for LEFT/RIGHT — a CSS length. */
    size?: string;
    minSize?: string;
    maxSize?: string;
    /** The inner edge can be dragged. */
    resizable?: boolean;
    /** Default `"VIEWPORT"`; `"CONTAINER"` stays inside the nearest positioned container. */
    scope?: "VIEWPORT" | "CONTAINER";
    /** Default `"OVERLAY"`; `"PUSH"` takes room beside the content. */
    mode?: "OVERLAY" | "PUSH";
    closable?: boolean;
    onClose?: UiTrigger;
    /** `{state}` in its URL becomes OPEN, MINIMIZED or CLOSED. */
    onStateChange?: UiTrigger;
}

/**
 * Several drawers at one edge, and how they get on with each other (mirrors
 * UiDrawerGroup.java). `SHARE`: the open ones divide the edge between them,
 * side by side. `STACK`: they lie on top of each other; `active` is in front,
 * the others peek with their header bars, a click on a bar brings it forward.
 * The group owns edge, scope, mode and the strip's size; a drawer inside
 * ignores its own.
 */
export interface UiDrawerGroup extends UiNodeBase {
    type: "drawer-group";
    drawers?: UiDrawer[];
    /** Default `"RIGHT"`. */
    edge?: "TOP" | "BOTTOM" | "LEFT" | "RIGHT";
    scope?: "VIEWPORT" | "CONTAINER";
    mode?: "OVERLAY" | "PUSH";
    /** Default `"SHARE"`. */
    arrange?: "SHARE" | "STACK";
    /** The strip's extent along the edge's axis — a CSS length. */
    size?: string;
    minSize?: string;
    maxSize?: string;
    resizable?: boolean;
    /** STACK: the id of the drawer in front; absent means "as it is". */
    active?: string;
    /** `{id}` in its URL becomes the id of the drawer brought to the front. */
    onActiveChange?: UiTrigger;
}

// ── Page wrapper (mirrors UiPage.java) ──────────────────────────────────────

export interface UiPage {
    /**
     * Jackson writes this on every page — UiPage extends UiNode on the Java
     * side, so the wire format carries the discriminator and, when they are
     * set, the fields every node has.
     *
     * It is deliberately not a member of the {@link UiNode} union all the
     * same: neither renderer dispatches a page as a node. The SPA unwraps it
     * in `applyPage`, the server has its own `renderPage` entry point, and no
     * `page` handler is registered in either. Putting it in the union would
     * promise something that falls through to the unknown-type dump.
     */
    type: "page";
    /** Optional, exactly as on the Java side — a page rarely has one. */
    id?: string;
    title?: string;
    cssClass?: string;
    display?: "HIDDEN" | "BLANK";
    onClick?: UiTrigger;
    onDblClick?: UiTrigger;
    onHover?: UiTrigger;
    onLeave?: UiTrigger;
    onChange?: UiTrigger;
    onInput?: UiTrigger;
    navigate?: string;
    node?: UiNode;
    /** Transient toasts to surface alongside the page content. */
    toasts?: UiToast[];
    /**
     * Dialogs open on this page. Each is a {@link UiDialog} node identified by
     * its id; the bus paints them into the body-level `#sui-dialogs` host on
     * every applyPage. Opening one later is an APPEND into that host, closing
     * it a REMOVE by id.
     */
    dialogs?: UiDialog[];
    /**
     * Server-known SSE streams the SPA may want to re-attach to. On every
     * applyPage the bus walks this list and opens a GET reconnect for any
     * channelId it doesn't already have a live reader for — survives
     * navigations, F5, and second tabs joining the same session.
     */
    activeStreams?: UiPageActiveStream[];
    /**
     * Headers the bus sends with every request a trigger on this page fires,
     * to this page's own origin. An answer carrying a header of the same name
     * replaces its value; the next page replaces the whole set. While a page
     * carries any, the bus fires its triggers one after the other.
     */
    requestHeaders?: Record<string, string>;
    /**
     * The bus fires this page's triggers one after the other, so answers that
     * build on each other are applied in order. Implied by requestHeaders.
     */
    sequentialTriggers?: boolean;
}

/**
 * A modal dialog overlay — a first-class UiNode (mirrors UiDialog.java).
 * Rendered as a fixed-position overlay wherever it sits in the tree, so it is
 * opened by APPENDing it into the `#sui-dialogs` host and closed by REMOVE-ing
 * it by id. Pages declare their initially-open dialogs in `UiPage.dialogs`;
 * there is no singular `dialog` field or `closeDialog` flag any more, and
 * several dialogs can be stacked, each addressed by its own id.
 */
export interface UiDialog extends UiNodeBase {
    type: "dialog";
    /** URL the close button navigates to (SSR closes by navigation). */
    closeHref?: string;
    /**
     * Fired when the user closes the dialog (×, backdrop, Escape) instead of
     * removing it on the client: the server's answer removes it, or keeps it.
     * Without JavaScript the × posts to its URL. Wins over `closeHref`.
     */
    onClose?: UiTrigger;
    /** The dialog body. Same UiNode types as a regular page node. */
    node?: UiNode;
}

export interface UiPageActiveStream {
    channelId: string;
    /** GET endpoint that opens a fresh SSE connection and replays missed events. */
    resumeUrl: string;
    label?: string;
    returnHref?: string;
    /** What the owning page calls itself, for surfaces that link back to it. */
    returnLabel?: string;
}

// ── Patches (mirrors UiPatch.java) ──────────────────────────────────────────

export type PatchOp = "REPLACE" | "APPEND" | "CLEAR" | "REMOVE" | "MERGE";

export interface UiPatchOperation {
    op: PatchOp;
    targetId: string;
    /** Required for REPLACE and APPEND, omitted for CLEAR, REMOVE and MERGE. */
    node?: UiNode | { type: string; [k: string]: unknown };
    /**
     * The fields to change, for MERGE. Everything the target carries and this
     * map does not name is left exactly as it was, and an explicit `null`
     * clears a field rather than being ignored — so a state can be turned off
     * as well as on.
     */
    attributes?: Record<string, unknown>;
}

export interface UiPatch {
    patches: UiPatchOperation[];
    /** Toasts to display alongside the patch operations. */
    toasts?: UiToast[];
}

// ── Toasts (mirrors UiToast.java) ──────────────────────────────────────────

export type UiToastLevel = "INFO" | "SUCCESS" | "WARN" | "ERROR";

export interface UiToast {
    level: UiToastLevel;
    title?: string;
    message: string;
    /** Auto-dismiss timeout in ms. 0 = sticky (user-dismiss only). */
    durationMs: number;
}
