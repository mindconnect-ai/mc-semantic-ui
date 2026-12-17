import type {
    UiNode, UiField, UiAction, UiActionMenu, UiLink, UiListItem, UiTrigger, Pagination,
    UiForm, UiDetail, UiTable, UiTableColumn, UiTableRow,
    UiList, UiTree, UiTreeNode, UiMenu, UiMenuItem, UiMenuButton, UiSection, UiSectionEntry, UiStack, UiScrollPane, UiIFrame, UiAppShell, UiHeader,
    UiText, UiIcon, UiSpinner, UiProgress, UiUpload, UiFieldGroup, UiDialog, UiDrawer, UiDrawerGroup, UiPatch, UiPatchOperation,
} from "./model.js";

// Per-type render functions live under {@code ./renderers/}. They're
// imported here only to be registered as default handlers — the dispatcher
// itself never calls them directly.
import { renderForm }         from "./renderers/form.js";
import { renderDetail }       from "./renderers/detail.js";
import { renderList, outlineList } from "./renderers/list.js";
import { renderTree, renderTreeNode } from "./renderers/tree.js";
import { renderMenu, renderMenuItem } from "./renderers/menu.js";
import { renderMenuButton, renderActionMenu, outlineActionMenu, outlineMenuButton, outlineMenuItem } from "./renderers/menu-button.js";
import { renderSection }      from "./renderers/section.js";
import { renderSectionEntry } from "./renderers/section-entry.js";
import { renderStack }        from "./renderers/stack.js";
import { renderScrollPane }   from "./renderers/scrollpane.js";
import { renderIFrame }       from "./renderers/iframe.js";
import { renderTable, outlineTable, tableRowParts, renderTableRow, renderEmptyTableRow } from "./renderers/table.js";
import { renderColumn }       from "./renderers/column.js";
import { renderRow }          from "./renderers/row.js";
import { renderHeader }       from "./renderers/header.js";
import { renderText }         from "./renderers/text.js";
import { renderLink }         from "./renderers/link.js";
import { renderAction, outlineAction } from "./renderers/action.js";
import { renderField, outlineField } from "./renderers/field.js";
import { renderFieldGroup }   from "./renderers/fieldgroup.js";
import { renderDialog }       from "./renderers/dialog.js";
import { renderDrawer, keepDrawerStates, outlineDrawer } from "./renderers/drawer.js";
import { renderDrawerGroup, outlineDrawerGroup } from "./renderers/drawer-group.js";
import { renderUpload }       from "./renderers/upload.js";
import { renderIconNode, addIconSprite } from "./renderers/icon.js";
import { renderSpinner }      from "./renderers/spinner.js";
import { renderProgress }     from "./renderers/progress.js";
// Icon rendering is behind a swappable resolver — re-exported so apps can
// point at a different sprite / inline SVG / icon font.
export {
    renderIcon, setIconResolver, getIconResolver, setIconSpriteUrl, spriteIconResolver,
    addIconSprite, removeIconSprite, iconSpritesInUse, spriteUrlFor,
    type IconResolver, type IconOpts,
} from "./renderers/icon.js";
// Menu state machine — re-exported so apps can restore a user's persisted
// collapse choice after mount (restoreMenuState) and drive it programmatically.
export {
    restoreMenuState, applyMenuState, cycleMenuState, menuStateOf,
    MENU_STATES, type MenuState,
} from "./renderers/menu.js";
// Priority-plus overflow for any single-row container marked
// data-sui-overflow="menu" (tab bars, header extras, your own toolbars).
// The event bus wires it on every mount, so apps rarely call it directly.
export { wireOverflow } from "./renderers/overflow.js";
// Older, container-specific names — thin aliases over wireOverflow.
export { wireTabOverflow } from "./renderers/tabs.js";
export { wireHeaderOverflow } from "./renderers/header-overflow.js";
// Menu-button popovers — apps call it once after mount to activate the
// click-positioned dropdown / context menus (UiMenuButton).
export { wireMenuButtons } from "./renderers/menu-button.js";
// CSRF tokens for requests the app makes itself; the SuiEventBus adds them on its own.
export { withCsrf, findCsrfToken, needsCsrfToken, type CsrfOptions, type CsrfToken } from "./csrf.js";
// Themes: which one is on, and a picker the app can put in its header.
export {
    applyTheme, currentTheme, installThemeSwitch, renderThemeSwitch,
    SUI_THEMES, STORAGE_KEY as THEME_STORAGE_KEY, DEFAULT_THEME,
    type SuiTheme, type ThemeSwitchOptions,
} from "./theme.js";
// Default item-handler for the UiList rendering — set on the SuiRenderer at
// construction time. An item is a node of type "item" and goes through the
// dispatcher like any other; the handler slot is the older way of replacing
// how a row is drawn, and the "item" handler delegates to it.
import { defaultRenderItem } from "./renderers/shared.js";
import { suggestPicksUnder } from "./renderers/suggest.js";
import type { OutlineHandler } from "./snapshot.js";
import { renderAppShell } from "./renderers/app-shell.js";

/**
 * A handler renders one node of a specific {@link UiNode#type} to an HTML
 * string. It receives the owning {@link SuiRenderer} so it can recurse via
 * {@code renderer.render(child)} — never call sibling handlers directly,
 * otherwise application overrides won't be honoured throughout the tree.
 *
 * <p>The constraint is intentionally loose ({@code type: string}) rather than
 * {@code extends UiNode}: extensions register their own node shapes that
 * don't appear in the core union, but the dispatcher only needs the
 * {@code type} discriminator to route.
 */
export type NodeHandler<N extends { type: string } = UiNode> =
    (node: N, renderer: SuiRenderer) => string;

/**
 * How a list's row is drawn. The same thing as a {@link NodeHandler} for the
 * type {@code "item"} — {@link SuiRenderer#registerItemHandler} is the older
 * spelling of {@code register("item", …)}, kept because applications use it.
 */
export type ItemHandler = (item: UiListItem, renderer: SuiRenderer) => string;

/** Re-exported so an extension registering an outline imports one module. */
export type { OutlineHandler, OutlineContext, OutlineResult, OutlineNodeSpec, OutlineItemSpec } from "./snapshot.js";

/**
 * Pluggable renderer for the semantic-ui node tree.
 *
 * Designed for instance use, not as a module-scope singleton — multiple
 * renderers can coexist on the same page (e.g. main app + embedded widget,
 * each with its own custom node types).
 *
 * Built-in node types are wired by {@link installDefaultHandlers}, which the
 * default-exported {@link createDefaultRenderer} calls for you. Application
 * code registers custom or overriding handlers via {@link SuiRenderer#register}.
 *
 * Handlers should recurse through the owning renderer instance
 * ({@code renderer.render(child)}) rather than reaching for the default
 * exports, so overrides apply to the whole subtree.
 */
/**
 * Renders the loading overlay shown by the renderer's default loading
 * indicator. Apps that want a different look register their own via
 * {@link SuiRenderer#setLoadingIndicator}.
 */
export interface LoadingIndicator {
    show(root: HTMLElement): void;
    hide(root: HTMLElement): void;
}

export class SuiRenderer {
    private readonly handlers = new Map<string, NodeHandler<any>>();
    /**
     * How each node type describes itself in a snapshot — see
     * {@link #registerOutline}. A type with no entry is described by the
     * general rules, which is what a plugin's node gets before its extension
     * is installed.
     */
    private readonly outlines = new Map<string, OutlineHandler<any>>();
    /** Node types already reported as having no handler — warned once each. */
    private readonly warnedMissing = new Set<string>();
    private itemHandler: ItemHandler = defaultRenderItem;
    private rootElement: HTMLElement | null = null;
    /**
     * The model each rendered id came from, for {@link #applyPatch}'s MERGE.
     *
     * <p>Only what this renderer has drawn is in here. A page delivered as
     * server-rendered HTML was never drawn by the client, so a merge against
     * one of its nodes has nothing to merge into until something re-renders
     * that subtree — navigating, or any other patch. That is a deliberate
     * limit: the alternative is the server writing every node's model into the
     * HTML, which doubles the size of every page to serve the rare merge.
     */
    private readonly models = new Map<string, UiNode>();
    /**
     * The tree as it stands on the screen: the page last mounted, with every
     * patch since applied to it — a REPLACE swaps a subtree, a MERGE writes
     * over one, an APPEND adds a child, a REMOVE drops one.
     *
     * <p>The {@link #models} map answers "what was the node with this id?";
     * this answers "what does the screen show?", which needs the shape as
     * well as the nodes. {@code SuiEventBus#snapshot} reads it to say what is
     * on the screen without the DOM having to be parsed back into a model.
     */
    private treeRoot: UiNode | null = null;
    /**
     * Every id in {@link #treeRoot}, with the object or array that holds it —
     * the index behind {@link #nodeById} and every patch's lookup.
     *
     * <p>Filled when a tree is mounted and kept up as patches change it: the
     * subtree a patch brings is indexed, the subtree it takes away is dropped,
     * both walks proportional to what changed rather than to the page.
     *
     * <p>Every read still checks its entry — the place has to hold a node with
     * that id — and falls back to a walk when it does not. So a miss costs
     * time, never a wrong answer: the failure mode of an index is that it says
     * something confidently and is wrong, and this one cannot.
     */
    private readonly located = new Map<string, { parent: Record<string, unknown> | unknown[]; key: string | number }>();
    /** Patch targets already reported as missing from the copy; warned once each. */
    private readonly warnedAdrift = new Set<string>();
    /** Reads the values the user has put into the controls under an element; see {@link #setInputReader}. */
    private inputReader: InputReader | null = null;
    private loadingDepth = 0;
    private loadingIndicator: LoadingIndicator = defaultLoadingIndicator;
    private morpher: Morpher = innerHtmlMorpher;
    private morphPromise: Promise<Morpher> | null = null;

    /**
     * Optionally bind the renderer to a host element. Once mounted,
     * {@link SuiRenderer#mount} and {@link SuiRenderer#applyPatch} write
     * directly into it, which is the simplest way to wire the renderer into
     * a page that has a single content container. Callers that need finer
     * control (e.g. an app that owns its own patch dispatcher) can leave
     * the constructor argument empty and keep using the lower-level
     * {@link SuiRenderer#render} string API.
     *
     * <p>Constructing a renderer touches the network not at all: the
     * Idiomorph load starts at the first DOM write (see {@link #morph}).
     */
    constructor(rootElement?: HTMLElement | null) {
        if (rootElement) this.rootElement = rootElement;
    }

    /**
     * Every DOM write goes through here, which is also the only place that
     * can trigger the Idiomorph load.
     *
     * <p>The load used to start in the constructor. That made
     * {@code new SuiRenderer()} reach for a CDN even when the instance was
     * only ever going to be used for its {@link #render} string API — the
     * server-side-rendering case, where there is no DOM to morph and the
     * fetch is pure cost: an outbound request to a third-party host from a
     * backend process, one warning per instance in the log, and a DNS
     * failure per construction in a network-restricted environment. Binding
     * it to the first write means a renderer that only ever builds strings
     * stays entirely offline, while a renderer in a browser is unaffected:
     * its first write is a {@code mount} that happens microseconds later.
     */
    private morph(target: HTMLElement, newContent: string, mode: "innerHTML" | "outerHTML"): void {
        this.kickoffMorphLoad();
        this.morpher(target, newContent, mode);
    }

    /**
     * Loads Idiomorph from the CDN and installs it as the active morpher.
     * Called on the first DOM write, so the first paint is almost always the
     * innerHTML fallback; every subsequent swap uses Idiomorph.
     */
    private kickoffMorphLoad(): void {
        if (this.morphPromise) return;
        this.morphPromise = import(/* @vite-ignore */ IDIOMORPH_URL)
            .then(mod => {
                const lib = (mod.Idiomorph ?? mod.default ?? mod) as IdiomorphLib;
                if (typeof lib?.morph !== "function") {
                    throw new Error("Idiomorph: unexpected module shape");
                }
                this.morpher = idiomorphMorpher(lib);
                return this.morpher;
            })
            .catch(err => {
                console.warn("SuiRenderer: Idiomorph load failed; falling back to innerHTML morph", err);
                return this.morpher;
            });
    }

    /**
     * Adds an icon set: tokens starting with {@code prefix} (e.g.
     * {@code "brand-"}) come from the sprite at {@code url}. The same as the
     * module function {@code addIconSprite}, reached through the renderer so
     * the asset registry's {@code installAll(renderer, bus)} registers the
     * sets with the icon module this renderer really uses — wherever that
     * module was loaded from.
     */
    addIconSprite(prefix: string, url: string): this {
        addIconSprite(prefix, url);
        return this;
    }

    /**
     * Replaces the morpher with a custom implementation. Useful for apps
     * that bundle Idiomorph themselves, want a different morph library, or
     * deliberately disable morphing (e.g. for SSR snapshot diffing).
     */
    setMorpher(morpher: Morpher): this {
        this.morpher = morpher;
        // Cancel the in-flight CDN load — the app has chosen explicitly.
        this.morphPromise = Promise.resolve(morpher);
        return this;
    }

    /**
     * Registers (or replaces) a handler for one node type. Returns
     * {@code this} for chaining. The node type {@code N} can be a core
     * {@link UiNode} subtype or any extension-defined shape that carries a
     * {@code type: string} discriminator.
     */
    register<N extends { type: string }>(type: N["type"], handler: NodeHandler<N>): this {
        this.handlers.set(type, handler as unknown as NodeHandler);
        // A node of this type may already be in the root as a placeholder,
        // drawn before its plugin was installed. (The root only: a renderer
        // used for strings must not reach for a document.)
        if (this.rootElement) this.upgradePlaceholders(this.rootElement, type);
        return this;
    }

    /**
     * Re-renders the placeholders ({@code .sui-custom-missing}) whose type now
     * has a handler, from the model this renderer holds for their id. A node
     * whose type had no renderer — a plugin's node on a server-rendered page,
     * or one drawn before the plugin was installed — becomes the real thing
     * once the plugin registers. The event bus calls it after every change to
     * its root, the asset registry's {@code installAll} once its extensions
     * are installed, and {@link #register} for the type it adds, in the
     * attached root. Returns how many it replaced.
     */
    upgradePlaceholders(scope: ParentNode, onlyType?: string): number {
        let replaced = 0;
        // No DOM to look in (server-side use, a test's stand-in document).
        if (typeof scope?.querySelectorAll !== "function") return 0;
        const placeholders = scope.querySelectorAll<HTMLElement>(".sui-custom-missing[data-type][id]");
        for (const element of Array.from(placeholders)) {
            const type = element.getAttribute("data-type")!;
            if ((onlyType && type !== onlyType) || !this.handlers.has(type)) continue;
            const model = this.models.get(element.id) as { type?: string } | undefined;
            if (!model || model.type !== type) continue;
            this.replaceElement(element, model as { type: string });
            replaced++;
        }
        return replaced;
    }

    /** Replaces the list-item handler. The default supports the full UiListItem shape. */
    registerItemHandler(handler: ItemHandler): this {
        this.itemHandler = handler;
        return this;
    }

    /** Returns true if a handler is registered for the given type. */
    has(type: string): boolean {
        return this.handlers.has(type);
    }

    /**
     * Registers how a node type describes itself in a snapshot — its words,
     * its rows, which of its children can be filled in or pressed, and any
     * state only the screen knows.
     *
     * <p>It belongs beside the painter for the same type: what a node shows
     * and what it says about itself are one piece of knowledge, and for an
     * extension's node it is the only place that knows what its own fields
     * mean. A type that registers none is described by the general rules —
     * its words, and every child node below it.
     */
    registerOutline<N extends { type: string } = UiNode>(type: string, handler: OutlineHandler<N>): this {
        this.outlines.set(type, handler as OutlineHandler);
        return this;
    }

    /** The outline handler for a type, if one is registered. */
    outlineFor(type: string): OutlineHandler | undefined {
        return this.outlines.get(type);
    }

    /**
     * Renders a node tree to an HTML string. A type with no handler — a
     * plugin's node whose extension is not installed — renders as a small
     * placeholder ({@link renderMissing}) and is named once in the console;
     * the rest of the page renders as usual, and the placeholder is replaced
     * when a handler for the type is registered.
     */
    render(node: { type: string } | null | undefined): string {
        if (node == null) return "";
        // This is the one place every node passes through, so it is where a
        // tree is brought up to date (see adopt) and where each id's model is
        // remembered: MERGE changes a few fields of a node and leaves the rest
        // alone, which means the client has to know what the rest were.
        adopt(node as Record<string, unknown>);
        const id = (node as { id?: string }).id;
        if (id) this.models.set(id, node as UiNode);
        const handler = this.handlers.get(node.type);
        if (!handler) {
            if (!this.warnedMissing.has(node.type)) {
                this.warnedMissing.add(node.type);
                console.warn(`SuiRenderer: no renderer registered for node type "${node.type}" — is the extension that renders it installed? Showing a placeholder.`);
            }
            return renderMissing(node);
        }
        return handler(node, this);
    }

    /**
     * Binds the renderer to a host element (or rebinds it). Subsequent
     * {@link #mount} calls will replace the host's content with the rendered
     * tree. Returns {@code this} for chaining.
     */
    attach(rootElement: HTMLElement): this {
        this.rootElement = rootElement;
        return this;
    }

    /**
     * Returns the currently attached host element, or {@code null} when the
     * renderer is being used in pure-string mode (e.g. for patch dispatching
     * outside the host root).
     */
    root(): HTMLElement | null {
        return this.rootElement;
    }

    /**
     * Renders the node and merges the result into the attached host
     * element via the active morpher. Existing DOM nodes survive the swap
     * when they have matching {@code id}s, which preserves focus, scroll
     * position and CSS animation state on the unchanged subtree. Throws
     * when no host has been provided.
     *
     * <p>The node is kept, not copied: it becomes {@link #tree}, and later
     * patches write into it (an APPEND pushes into one of its arrays, a
     * REMOVE deletes from one). Hand over a tree the caller is done with —
     * a page built per render, or a response just parsed — not a literal that
     * is going to be mounted a second time.
     */
    mount(node: { type: string } | null | undefined): this {
        // A new page: whatever the old one's ids meant, they do not mean it
        // any more. The render below refills this for the tree it draws.
        this.warnedAdrift.clear();
        this.models.clear();
        if (!this.rootElement) {
            throw new Error("SuiRenderer.mount(): no host element attached");
        }
        const html = this.render(node);
        const host = this.rootElement;
        this.treeRoot = (node ?? null) as UiNode | null;
        if (this.treeRoot) this.indexTree();
        this.withViewTransition(() => this.morph(host, html, "innerHTML"));
        this.treeChanged(this.treeRoot?.id, "MOUNT");
        return this;
    }

    /**
     * Renders the node and replaces {@code element} itself (not just its
     * contents) via the active morpher. Use it when the re-render has to
     * refresh attributes on the element as well — a table whose
     * {@code data-node} model changed, for instance. Matching {@code id}s
     * still survive the swap, so focus and scroll are preserved.
     */
    replaceElement(element: HTMLElement, node: { type: string } | null | undefined): void {
        this.morph(element, this.render(node), "outerHTML");
    }

    /**
     * Renders the node and merges it into the given element via the active
     * morpher. Used by the patch dispatcher to replace sub-trees identified
     * by {@code id} without touching the surrounding DOM.
     */
    renderInto(element: HTMLElement, node: { type: string } | null | undefined): void {
        this.morph(element, this.render(node), "innerHTML");
    }

    /**
     * Tells the renderer how to read what the user has entered below an
     * element — {@code field id → value}, the shape a form submits. The event
     * bus installs its own reader; a renderer without one keeps no user input
     * across a MERGE (see {@link #applyPatch}).
     */
    setInputReader(reader: InputReader | null): this {
        this.inputReader = reader;
        return this;
    }

    /**
     * Seeds the model index from a tree this renderer did not draw.
     *
     * <p>A hybrid page arrives as finished HTML with its model parked in a
     * `<script type="application/json">`; walking it here is what lets a MERGE
     * work on the very first patch, before anything has been re-rendered.
     *
     * <p>Additive: it fills in what it walks and disturbs nothing else, so
     * calling it on an already-live page is harmless.
     */
    seedModels(node: { type: string } | null | undefined): this {
        this.indexModel(node);
        // The page the server drew is also the tree on the screen — without
        // this a snapshot of a server-rendered page would have nothing to
        // describe until the first client render.
        if (!this.treeRoot && node) { this.treeRoot = node as UiNode; this.indexTree(); }
        return this;
    }

    /** Walks a tree, remembering every node that has an id. */
    private indexModel(node: unknown): void {
        if (node == null || typeof node !== "object") return;
        if (Array.isArray(node)) {
            for (const child of node) this.indexModel(child);
            return;
        }
        const record = node as Record<string, unknown>;
        adopt(record);
        // Only nodes: a UiNode always says what type it is, and this keeps the
        // walk out of the data maps a table's rows carry.
        if (typeof record.type === "string" && typeof record.id === "string" && record.id) {
            this.models.set(record.id, record as unknown as UiNode);
        }
        for (const value of Object.values(record)) {
            if (value != null && typeof value === "object") this.indexModel(value);
        }
    }

    /** Renders one list item. Exposed so list handlers can delegate. */
    /**
     * The node an id was last rendered (or seeded) from — what a MERGE starts
     * from, and what a component that redraws itself reads, as the calendar
     * does when it moves to another period. Undefined for an id this renderer
     * has not seen.
     */
    modelOf(id: string): UiNode | undefined {
        return this.models.get(id);
    }

    /**
     * The tree as it stands on the screen — the page last mounted with every
     * patch since applied to it. {@code null} before the first render.
     *
     * <p>The live object, not a copy: callers read it, they do not keep it or
     * write to it. {@code SuiEventBus#snapshot} is the intended reader.
     */
    tree(): UiNode | null {
        return this.treeRoot;
    }

    /**
     * Where a node with this id sits in {@link #treeRoot}: the object or array
     * that holds it, and the key it is held under. {@code null} when the tree
     * does not have it.
     *
     * <p>Generic on purpose — anything with a {@code type} is a node, wherever
     * it hangs — so a plugin's own node shape is found like a built-in one,
     * and no list of "which property holds children" has to be maintained.
     */
    private locate(id: string): { parent: Record<string, unknown> | unknown[]; key: string | number } | null {
        const cached = this.located.get(id);
        if (cached && isNodeWithId(heldAt(cached), id)) return cached;
        const found = this.walkFor(id);
        if (found) this.located.set(id, found); else this.located.delete(id);
        return found;
    }

    /**
     * The node with this id as it stands in the copy, or undefined. O(1)
     * through the index, with the same verified fallback as {@link #locate} —
     * what {@code SuiEventBus#snapshot} resolves its {@code root} with.
     *
     * <p>Unlike {@link #modelOf} this answers only for what is on the screen:
     * a node the page has since dropped is gone from here, where the model
     * index still holds the descendants of anything removed.
     */
    nodeById(id: string): UiNode | undefined {
        if (this.treeRoot && (this.treeRoot as { id?: string }).id === id) return this.treeRoot;
        const at = this.locate(id);
        return at ? (heldAt(at) as UiNode) : undefined;
    }

    /** Records every node of a subtree, with the place that holds it. */
    private indexSubtree(node: unknown, parent: Record<string, unknown> | unknown[], key: string | number): void {
        if (!isNodeLike(node)) return;
        const id = (node as { id?: unknown }).id;
        if (typeof id === "string" && id) this.located.set(id, { parent, key });
        for (const [childKey, value] of Object.entries(node as Record<string, unknown>)) {
            if (Array.isArray(value)) {
                value.forEach((entry, i) => this.indexSubtree(entry, value, i));
            } else if (isNodeLike(value)) {
                this.indexSubtree(value, node as Record<string, unknown>, childKey);
            }
        }
    }

    /** Forgets every id of a subtree — what a patch took off the screen. */
    private dropFromIndex(node: unknown): void {
        if (!isNodeLike(node)) return;
        const id = (node as { id?: unknown }).id;
        // Only the entry that still points at this very node: a REPLACE has
        // already registered the new node under the same id.
        if (typeof id === "string" && id && heldAt(this.located.get(id) ?? { parent: {}, key: "" }) === node) {
            this.located.delete(id);
        }
        for (const value of Object.values(node as Record<string, unknown>)) {
            if (Array.isArray(value)) value.forEach(entry => this.dropFromIndex(entry));
            else if (isNodeLike(value)) this.dropFromIndex(value);
        }
    }

    /** The full walk {@link #locate} falls back to. */
    private walkFor(id: string): { parent: Record<string, unknown> | unknown[]; key: string | number } | null {
        const seen = new Set<unknown>();
        const walk = (value: unknown): { parent: Record<string, unknown> | unknown[]; key: string | number } | null => {
            if (value == null || typeof value !== "object" || seen.has(value)) return null;
            seen.add(value);
            if (Array.isArray(value)) {
                for (let i = 0; i < value.length; i++) {
                    if (isNodeWithId(value[i], id)) return { parent: value, key: i };
                    const hit = walk(value[i]);
                    if (hit) return hit;
                }
                return null;
            }
            const record = value as Record<string, unknown>;
            for (const [key, child] of Object.entries(record)) {
                if (isNodeWithId(child, id)) return { parent: record, key };
                const hit = walk(child);
                if (hit) return hit;
            }
            return null;
        };
        return walk(this.treeRoot);
    }

    /** The subtree a patch targets, swapped for the node the patch brought. */
    private replaceInTree(id: string, node: UiNode | null | undefined): boolean {
        if (!node) return true;
        if (this.treeRoot && (this.treeRoot as { id?: string }).id === id) {
            const old = this.treeRoot;
            this.treeRoot = node;
            this.indexTree();
            if (old !== node) this.dropFromIndex(old);
            return true;
        }
        const at = this.locate(id);
        if (!at) return false;
        const old = heldAt(at);
        if (Array.isArray(at.parent)) at.parent[at.key as number] = node;
        else at.parent[at.key as string] = node;
        this.indexSubtree(node, at.parent, at.key);
        // After the new subtree is in: an id it re-uses keeps its fresh entry.
        if (old !== node) this.dropFromIndex(old);
        return true;
    }

    /**
     * The node a patch appended, added to the target's children in the copy —
     * a list's {@code items} when a list was appended to a list, otherwise the
     * first array of children the target has, and a fresh {@code children}
     * when it has none yet (which is what the DOM just did to it).
     */
    private appendInTree(id: string, node: UiNode | null | undefined): boolean {
        if (!node) return true;
        const target = this.nodeInTree(id);
        if (!target) return false;
        if ((node as { type?: string }).type === "list" && Array.isArray(target.items)) {
            const items = (node as unknown as { items?: unknown[] }).items ?? [];
            const into = target.items as unknown[];
            for (const item of items) this.indexSubtree(item, into, into.push(item) - 1);
            return true;
        }
        for (const key of ["children", "items", "nodes", "entries", "content"]) {
            const into = target[key];
            if (Array.isArray(into)) {
                this.indexSubtree(node, into, into.push(node) - 1);
                return true;
            }
        }
        target.children = [node];
        this.indexSubtree(node, target.children as unknown[], 0);
        return true;
    }

    /** CLEAR emptied the element; the copy drops the target's children too. */
    private clearInTree(id: string): boolean {
        const target = this.nodeInTree(id);
        if (!target) return false;
        for (const [key, value] of Object.entries(target)) {
            if (Array.isArray(value) && value.some(v => isNodeLike(v))) target[key] = [];
            else if (isNodeLike(value)) delete target[key];
        }
        return true;
    }

    /** The removed node, gone from the copy as it is gone from the screen. */
    private removeFromTree(id: string): boolean {
        if (this.treeRoot && (this.treeRoot as { id?: string }).id === id) {
            const gone = this.treeRoot;
            this.treeRoot = null;
            this.dropFromIndex(gone);
            return true;
        }
        const at = this.locate(id);
        if (!at) return false;
        const gone = heldAt(at);
        if (Array.isArray(at.parent)) {
            at.parent.splice(at.key as number, 1);
            // Everything after the removed entry has moved up one place.
            this.reindexArray(at.parent);
        } else {
            delete at.parent[at.key as string];
        }
        // The whole subtree left the screen, not just the node the patch named:
        // its children's ids are not on the page any more either, and an index
        // that still answered for them would describe something invisible.
        this.dropFromIndex(gone);
        return true;
    }

    /** Re-points the entries of an array whose entries have shifted. */
    private reindexArray(list: unknown[]): void {
        list.forEach((entry, i) => this.indexSubtree(entry, list, i));
    }

    /** Indexes the whole tree — after a mount, or a replaced root. */
    private indexTree(): void {
        this.located.clear();
        const root = this.treeRoot as unknown as Record<string, unknown> | null;
        if (!root) return;
        const id = typeof root.id === "string" ? root.id : "";
        // The root has no holder; its children are indexed against it.
        for (const [key, value] of Object.entries(root)) {
            if (Array.isArray(value)) value.forEach((entry, i) => this.indexSubtree(entry, value, i));
            else if (isNodeLike(value)) this.indexSubtree(value, root, key);
        }
        if (id) this.located.delete(id);
    }

    /** The node itself, as it sits in the copy. */
    private nodeInTree(id: string): Record<string, unknown> | null {
        if (this.treeRoot && (this.treeRoot as { id?: string }).id === id) {
            return this.treeRoot as unknown as Record<string, unknown>;
        }
        const at = this.locate(id);
        if (!at) return null;
        const held = Array.isArray(at.parent) ? at.parent[at.key as number] : at.parent[at.key as string];
        return (held ?? null) as Record<string, unknown> | null;
    }

    /**
     * Says on the document that the tree changed, naming the node that did:
     * {@code sui-tree-changed} with {@code {id, op}}. An application that
     * mirrors the screen somewhere else (an agent channel, a test harness)
     * listens instead of polling {@link #tree}.
     *
     * <p>Best-effort: a renderer used for strings has no document, and a test
     * stand-in may have no CustomEvent — neither is a reason to fail a render.
     */
    /**
     * Says once, on the console, that a patch changed the screen but not the
     * copy of the tree — the two now disagree, and a snapshot will show the
     * old node. Quiet about the cases where that is normal: before anything
     * was mounted, and for a target outside the renderer's root, which is
     * where the dialog host lives and its dialogs are not part of the page.
     */
    private noteAdrift(op: UiPatchOperation, target: HTMLElement): void {
        if (!this.treeRoot || this.warnedAdrift.has(op.targetId)) return;
        if (this.rootElement && !this.rootElement.contains?.(target)) return;
        this.warnedAdrift.add(op.targetId);
        console.warn(`SuiRenderer: ${op.op} on "${op.targetId}" changed the page but not the tree copy `
            + "— the node is not in it, so a snapshot will not show this change");
    }

    private treeChanged(id: string | undefined, op: string): void {
        try {
            if (typeof document === "undefined" || typeof CustomEvent !== "function") return;
            document.dispatchEvent?.(new CustomEvent("sui-tree-changed", { detail: { id: id ?? null, op } }));
        } catch { /* a document that cannot take events is not this method's problem */ }
    }

    /**
     * Draws one list row through the item handler. {@code render(item)} is
     * the same thing and the way to go — it also records the item's model for
     * a later MERGE; this stays for list handlers that delegate.
     */
    renderItem(item: UiListItem): string {
        return this.itemHandler(item, this);
    }

    /**
     * Applies a server-issued patch. Each operation targets an element by
     * {@code id} and either replaces it, appends to it, or clears it.
     *
     * <ul>
     *   <li><b>REPLACE</b> morphs the target's outer HTML so focus,
     *       selection and CSS-animation state on the unchanged subtree
     *       survive the swap (via Idiomorph; falls back to plain outerHTML
     *       replacement while the library is still loading).</li>
     *   <li><b>APPEND</b> appends the rendered node to the target. When the
     *       node is a {@link UiList}, items are appended directly into the
     *       target's {@code <ul>} so the list header isn't duplicated; the
     *       sentinel {@code [data-id="empty"]} placeholder, if present, is
     *       removed first. If the user was scrolled to the bottom of the
     *       container, the scroll position is updated to follow the new
     *       tail; otherwise it is left alone (so a user reading older
     *       messages isn't yanked away).</li>
     *   <li><b>MERGE</b> writes {@code attributes} over the target's model and
     *       re-renders it. What the user has entered in the target's fields
     *       since it was drawn is kept — the model still holds the value the
     *       server last sent — unless the merge supplies it: a {@code value}
     *       in the attributes of a field, or the list of fields itself.</li>
     *   <li><b>CLEAR</b> empties the target via the morpher.</li>
     *   <li><b>REMOVE</b> removes the target element itself from the DOM.
     *       When the target lives inside a list item, the wrapping {@code
     *       <li>} is dropped too, so transient placeholders disappear
     *       without leaving an empty row.</li>
     * </ul>
     *
     * <p>Read-position stability for prepended content is additionally
     * supported by the browser's native {@code overflow-anchor} (default in
     * {@code sui.css}).
     */
    applyPatch(patch: UiPatch | null | undefined): this {
        if (!patch || !patch.patches) return this;
        for (const op of patch.patches) {
            this.applyPatchOp(op);
        }
        return this;
    }

    private applyPatchOp(op: UiPatchOperation): void {
        const target = document.getElementById(op.targetId);
        if (!target) return;
        // Row/column patches inside a table are model updates, not DOM
        // morphs: the table re-renders from its embedded model so header,
        // cells and selection state stay consistent (a lone <tr>/<th> swap
        // couldn't re-render a column's cells or apply cellTemplates).
        if (this.applyTablePatch(op, target)) return;
        switch (op.op) {
            case "REPLACE": {
                if (!op.node) return;
                // A slot container (data-sui-slot) is part of a parent node's
                // own layout — the app shell's content area, for instance.
                // Replacing it outright would delete the container and its
                // layout classes along with the old content, so REPLACE on a
                // slot fills it instead. Everything else is a normal
                // outerHTML morph.
                const isSlot = target.hasAttribute("data-sui-slot");
                // Both APPEND and REPLACE can grow a chat-style scroll
                // container: APPEND adds a new item, REPLACE swaps a
                // streaming token-by-token message and the message gets
                // taller. Sample the scroller around either op so the
                // tail-chase fires for both.
                // A slot is the app shell's content area, so filling one is a
                // navigation: it gets the cross-fade. Everything else is a
                // component redrawing itself, very possibly once per token.
                // A drawer the user minimized stays minimized when the server
                // redraws it, unless the patch says otherwise.
                const node = keepDrawerStates(op.node, id => document.getElementById(id));
                const swap = () => this.withTailChase(target, () => {
                    this.morph(target, this.render(node), isSlot ? "innerHTML" : "outerHTML");
                });
                if (isSlot) this.withViewTransition(swap); else swap();
                if (!this.replaceInTree(op.targetId, node as UiNode)) this.noteAdrift(op, target);
                this.treeChanged(op.targetId, op.op);
                break;
            }
            case "APPEND": {
                if (!op.node) return;
                // For appends we deliberately don't morph: we want to add
                // new content, not reconcile against existing siblings.
                let added: Element[] = [];
                this.withTailChase(target, () => {
                    const type = (op.node as { type?: string }).type;
                    if (type === "list") {
                        added = this.appendListItems(target, op.node as { items?: UiListItem[] });
                    } else {
                        // Tree rows are <li>s that belong inside the tree's
                        // <ul> (root list or a node's children list), not at
                        // the end of the targeted container itself.
                        const host = type === "tree-node"
                            ? this.treeAppendHost(target) ?? target
                            : target;
                        const tmp = document.createElement("div");
                        tmp.innerHTML = this.render(op.node!);
                        while (tmp.firstChild) {
                            const child = tmp.firstChild;
                            host.appendChild(child);
                            if (child.nodeType === Node.ELEMENT_NODE) added.push(child as Element);
                        }
                    }
                });
                // After the tail-chase, never inside it: the scroller is
                // measured around the mutation, and an entering element must
                // not be mid-animation while that measurement happens.
                this.animateEnter(added);
                if (!this.appendInTree(op.targetId, op.node as UiNode)) this.noteAdrift(op, target);
                this.treeChanged(op.targetId, op.op);
                break;
            }
            case "MERGE": {
                const merged = this.mergeModel(op, target);
                if (!merged) return;
                // Straight back through REPLACE's path: the node is a whole
                // node again by now, and morphing it in is what keeps focus
                // and scroll on the parts that did not change.
                this.withTailChase(target, () => {
                    const isSlot = target.hasAttribute("data-sui-slot");
                    this.morph(target, this.render(merged), isSlot ? "innerHTML" : "outerHTML");
                });
                if (!this.replaceInTree(op.targetId, merged)) this.noteAdrift(op, target);
                this.treeChanged(op.targetId, op.op);
                break;
            }
            case "CLEAR":
                this.morph(target, "", "innerHTML");
                if (!this.clearInTree(op.targetId)) this.noteAdrift(op, target);
                this.treeChanged(op.targetId, op.op);
                break;
            case "REMOVE": {
                // Drop the target element entirely. If the target sits
                // inside a list item (<li>), drop the wrapping <li> so we
                // don't leave behind an empty list row.
                const li = target.closest("li");
                this.animateLeave(li ?? target);
                // And forget what it was: the id is free again, and a later
                // merge against it should say so rather than resurrect a
                // model for something no longer on the page.
                this.models.delete(op.targetId);
                if (!this.removeFromTree(op.targetId)) this.noteAdrift(op, target);
                this.treeChanged(op.targetId, op.op);
                break;
            }
        }
    }

    /**
     * Runs {@code mutate} and, if the surrounding scroll container was
     * already at the bottom before the mutation, scrolls it back to the
     * bottom afterwards. The container is found by walking up from
     * {@code target} until a vertically-scrollable ancestor is found, then
     * looking inside {@code target} if none up the tree qualifies (chat
     * pattern: list-div with inner scrolling {@code <ul>}).
     *
     * <p>The tail-chase scroll is deferred to the next animation frame so
     * the browser has finished its layout pass after {@code mutate} —
     * otherwise {@code scrollHeight} can still be stale and we end up
     * scrolling to the pre-mutation bottom, which leaves the appended
     * content hidden below the fold. A second {@code requestAnimationFrame}
     * pin covers the common case where the appended subtree contains
     * Markdown that paints in a follow-up frame (e.g. when the markdown
     * extension is still resolving its CDN import on first use).
     */
    // ── Patch animations ──────────────────────────────────────────────────

    /**
     * Whether APPEND animates its new elements in and REMOVE animates its
     * target out. On by default; set to {@code false} for a renderer driving
     * a screen where motion is wrong (a test harness, a print view, a
     * high-frequency feed).
     *
     * <p>Only these two operations animate, and that is deliberate. REPLACE
     * and MERGE are the streaming path — a chat turn REPLACEs the same node
     * once per token — so an enter animation there would restart several
     * times a second. APPEND and REMOVE are the only operations that put an
     * element on the page or take one off, which is exactly when an
     * animation has something to say.
     */
    animatePatches = true;

    /** Longest an enter/leave may take before it is cleaned up regardless. */
    private static readonly ANIMATION_TIMEOUT_MS = 1000;

    /**
     * Whether a patch should animate at all.
     *
     * <p>The hidden-document check is not an optimisation. Browsers do not
     * run {@code requestAnimationFrame} in a background tab, and both
     * animations below need a frame between setting up and starting — so in
     * a tab nobody is looking at they would freeze halfway and be cleaned up
     * by their timeout. Skipping outright gets the same result immediately,
     * and the user sees the finished state when they come back, which is
     * what they would have seen anyway.
     */
    private shouldAnimate(): boolean {
        return this.animatePatches && this.motionAllowed();
    }

    /**
     * Shared by every animation here: is motion wanted, and would it run?
     *
     * <p>Asked defensively, because this is the one thing in the renderer that
     * has to know about the environment it is in — and the string API is
     * documented to run on a Node backend with no DOM at all. Anything that is
     * not a browser answers "no", which is the right answer there anyway:
     * there is no frame to paint. So a missing `window`, a `document` that
     * throws on access, a `matchMedia` that is not a function — all of them
     * mean the same thing, and none of them is worth an exception escaping
     * into a patch.
     */
    private motionAllowed(): boolean {
        try {
            // A real browser, positively: no window, no frame to paint, and
            // nothing downstream of this gate — getComputedStyle, setTimeout,
            // HTMLElement — exists to be reached for. Asking the other way
            // round ("is anything missing?") let a stubbed document through
            // and the animation then tripped over the next global it wanted.
            if (typeof window === "undefined" || typeof document === "undefined") return false;
            if (document.hidden) return false;
            return !(typeof window.matchMedia === "function"
                && window.matchMedia("(prefers-reduced-motion: reduce)").matches);
        } catch {
            return false;
        }
    }

    /**
     * Whether a whole-view swap should go through the View Transition API.
     * On where the browser supports it; set to {@code false} to opt out.
     *
     * <p>Used for navigation only — {@link #mount} and a REPLACE that fills a
     * slot, which is what an app shell's content area is. Not for the other
     * operations: APPEND and REMOVE bring their own animation, and REPLACE on
     * anything else is the streaming path, where a full-page snapshot per
     * token would be a disaster.
     */
    viewTransitions = true;

    private shouldViewTransition(): boolean {
        if (!this.viewTransitions) return false;
        // Same reasoning as motionAllowed: asking about the environment must
        // not be the thing that breaks a renderer running outside one.
        try {
            return typeof document !== "undefined"
                && typeof document.startViewTransition === "function"
                && this.motionAllowed();
        } catch {
            return false;
        }
    }

    /**
     * Runs a whole-view swap inside a view transition where one is available,
     * and plainly where it is not.
     *
     * <p>The callback is deliberately allowed to run later than the call: the
     * API captures the old frame first and only then applies the change.
     * Nothing here depends on the DOM having changed by the time this
     * returns — the event bus re-runs its enhancers from a MutationObserver,
     * so they fire whenever the mutation actually lands.
     */
    private withViewTransition(mutate: () => void): void {
        if (!this.shouldViewTransition()) {
            mutate();
            return;
        }
        try {
            document.startViewTransition(mutate);
        } catch {
            // Nothing about a transition is worth losing the update over.
            mutate();
        }
    }

    /**
     * Marks freshly appended elements so the stylesheet can animate them in,
     * and takes the class back off once it has played.
     *
     * <p>The animation `sui.css` gives them moves opacity and transform only.
     * That is not a stylistic choice: APPEND runs inside
     * {@link #withTailChase}, which decides whether to follow the tail by
     * measuring the scroll container. An entering element that animated its
     * height would be measured mid-flight, and a chat would scroll to the
     * wrong place on every message.
     */
    private animateEnter(nodes: Element[]): void {
        if (!nodes.length || !this.shouldAnimate()) return;
        for (const node of nodes) {
            node.classList.add("sui-enter");
            const done = () => node.classList.remove("sui-enter");
            node.addEventListener("animationend", done, { once: true });
            // The class also has to come off when no animation runs at all —
            // a stylesheet that does not define one, a display:none ancestor,
            // a tab that was in the background the whole time.
            window.setTimeout(done, SuiRenderer.ANIMATION_TIMEOUT_MS);
        }
    }

    /**
     * Plays the element out and removes it when the transition ends.
     *
     * <p>Height is animated here, unlike on enter: REMOVE is not inside a
     * tail-chase, and a row that fades but keeps its space until it vanishes
     * reads as a bug. The height has to start from a concrete pixel value
     * for a transition to have anything to interpolate, so it is frozen
     * first and only collapsed in the next frame — a class that both
     * declared the transition and changed the value in one recalculation
     * would jump instead.
     */
    /** Longest of the element's declared transitions (delay included), in ms. */
    private transitionMillis(element: Element): number {
        const style = window.getComputedStyle(element);
        const toMs = (value: string) => value.split(",").map((part) => {
            const text = part.trim();
            const n = parseFloat(text);
            if (Number.isNaN(n)) return 0;
            return text.endsWith("ms") ? n : n * 1000;
        });
        const durations = toMs(style.transitionDuration);
        const delays = toMs(style.transitionDelay);
        return durations.reduce((max, d, i) => Math.max(max, d + (delays[i] ?? delays[0] ?? 0)), 0);
    }

    /**
     * Removes an element, letting it play out first: it takes the
     * {@code .sui-leave} class, and is dropped when the transition the
     * stylesheet declared for it has run. An element that is out of the
     * document flow — a dialog host, a toast — only fades; one in the flow
     * also collapses the space it held, so the rows below it close the gap
     * instead of jumping into it.
     *
     * <p>Public because REMOVE is not the only way something leaves the
     * page: the event bus closes a dialog on a backdrop click without ever
     * asking the server, and that should look the same as a close the server
     * ordered.
     *
     * <p>Falls back to a plain removal whenever an animation would not run
     * or would not be wanted — reduced motion, a hidden tab, a stylesheet
     * that declares no transition for the class.
     */
    removeAnimated(element: Element): void {
        this.animateLeave(element);
    }

    private animateLeave(element: Element): void {
        if (!this.shouldAnimate() || !(element instanceof HTMLElement)) {
            element.remove();
            return;
        }
        // Collapsing the height only means something for an element that
        // takes space in the flow. A fixed or absolutely positioned one — a
        // dialog host, a popover, a toast — holds no space to give back, and
        // animating its height would be a wipe nobody asked for. Those fade
        // and nothing else.
        const inFlow = !["fixed", "absolute"].includes(window.getComputedStyle(element).position);
        if (inFlow) element.style.height = `${element.offsetHeight}px`;
        element.classList.add("sui-leave");

        // The class carries the transition, and a stylesheet may not define
        // one — a replacement theme, an app that ships its own CSS, a node
        // in a hidden subtree. Without this check the element would sit
        // there, already collapsed, until the timeout below caught it.
        if (this.transitionMillis(element) <= 0) {
            element.style.removeProperty("height");
            element.remove();
            return;
        }

        let removed = false;
        const drop = () => {
            if (removed) return;
            removed = true;
            element.remove();
        };
        // Wait for however long the stylesheet actually asked for, rather
        // than for one named property to report back. Which property finishes
        // last depends on the theme, and a `transitionend` that never arrives
        // — the property was overridden, the element is in a background tab —
        // would leave the row collapsed but present until the hard cap below.
        window.setTimeout(drop, Math.min(this.transitionMillis(element) + 50,
                                         SuiRenderer.ANIMATION_TIMEOUT_MS));
        // …and let it go early if everything is visibly done sooner.
        element.addEventListener("transitionend", () => {
            if (window.getComputedStyle(element).opacity === "0"
                && (!inFlow || element.getBoundingClientRect().height === 0)) drop();
        });

        // A forced reflow, not requestAnimationFrame. Both make the frozen
        // height the transition's start value; only this one does so
        // synchronously, which keeps the leave in one code path instead of
        // splitting it across a callback that a browser is free never to run.
        void element.offsetHeight;
        element.style.opacity = "0";
        if (inFlow) {
            element.style.height = "0px";
            element.style.marginBlock = "0px";
            element.style.paddingBlock = "0px";
        }
    }

    private withTailChase(target: HTMLElement, mutate: () => void): void {
        const scroller = ancestorScroller(target) ?? findScroller(target);
        const wasAtBottom = scroller != null && isAtBottom(scroller);
        mutate();
        if (wasAtBottom && scroller) {
            requestAnimationFrame(() => {
                scroller.scrollTop = scroller.scrollHeight;
                requestAnimationFrame(() => {
                    scroller.scrollTop = scroller.scrollHeight;
                });
            });
        }
    }

    /**
     * The target with {@code op.attributes} written over it.
     *
     * <p>A shallow merge on purpose: naming a field replaces it whole, so
     * {@code items} or {@code fields} can be swapped without the server
     * describing how to reconcile a list. Deep-merging arrays is a much bigger
     * promise than this operation is making.
     *
     * @return {@code null} when the target was never rendered here, which is
     *         also logged — a merge that quietly does nothing is worse than
     *         one that says why
     */
    private mergeModel(op: UiPatchOperation, target: HTMLElement): UiNode | null {
        const current = this.models.get(op.targetId);
        if (!current) {
            console.warn("SuiRenderer: MERGE target has no known model", op.targetId);
            return null;
        }
        // Object.assign, not a spread of undefineds: an explicit null in
        // attributes has to land, or a state could be set but never cleared.
        const attributes = op.attributes ?? {};
        const merged = this.keepUserInput(Object.assign({}, current, attributes) as UiNode, attributes, target);
        this.models.set(op.targetId, merged);
        return merged;
    }

    /**
     * The merged node with the user's current input written into its fields.
     *
     * <p>The model of a field holds the value the server last sent. Between
     * that render and this merge the user may have typed, ticked or reordered,
     * and re-rendering from the model would put every control that does not
     * have focus back — a merge that only sets a {@code validationError}
     * would undo the input it is complaining about. So the values under the
     * target are read first and win, except where the merge itself says what
     * they are: a {@code value} in the attributes of a merged field, or a part
     * of the tree the attributes replace (a form's {@code fields}, say).
     *
     * <p>Copy on write: nodes without a field whose value changes come back as
     * they were.
     */
    private keepUserInput(merged: UiNode, attributes: Record<string, unknown>, target: HTMLElement): UiNode {
        const live = this.readUserInput(target);
        if (!live) return merged;
        // A field whose picks came from the server as suggestions knows their
        // labels only on the page: they are added to its options, or the redraw
        // would show the ids the picks stand for.
        return withUserInput(merged, live, key => Object.prototype.hasOwnProperty.call(attributes, key),
            suggestPicksUnder(target)) as UiNode;
    }

    /** What the user has entered below {@code target}, or {@code null} when there is nothing to keep. */
    private readUserInput(target: HTMLElement): Record<string, unknown> | null {
        if (!this.inputReader) return null;
        let live: Record<string, unknown>;
        try { live = this.inputReader(target); } catch { return null; }
        return live && Object.keys(live).length > 0 ? live : null;
    }

    /**
     * Handles patch ops that land inside a table. Tables render with their
     * full model embedded as {@code data-node} (see renderTable); a patch
     * edits that model and redraws as little as it has to:
     * <ul>
     *   <li>a row ({@code REPLACE}/{@code MERGE}/{@code REMOVE} on its id,
     *       {@code APPEND} of a {@code row} to the table) — that row's
     *       {@code <tr>}, and in it only the cells that came out different;
     *       every other row keeps its elements;</li>
     *   <li>a node inside the table (a field in a cell, a header button) —
     *       that node's element, as anywhere else;</li>
     *   <li>a column — the whole table, since it changes a cell in every
     *       row.</li>
     * </ul>
     * Returns {@code true} when consumed. Anything else — a patch on the
     * table itself, a node drawn from a cellTemplate or row action (whose
     * suffixed ids are not in the model) — goes the generic DOM path.
     *
     * <p>Rows used to be patched by redrawing the whole table from the
     * patched model. A morph keeps the elements but puts every control's
     * value back to the model's, so a row being edited lost what the user had
     * typed whenever any other row changed.
     */
    private applyTablePatch(op: UiPatchOperation, target: HTMLElement): boolean {
        const wrapper = target.closest<HTMLElement>('[data-sui="table"][data-node]');
        if (!wrapper) return false;
        let model: UiTable;
        try { model = JSON.parse(wrapper.getAttribute("data-node")!); }
        catch { return false; }
        const rows = model.rows ?? (model.rows = []);
        const cols = model.columns ?? (model.columns = []);
        const node = op.node as { type?: string; id?: string } | undefined;
        const rowIdx = rows.findIndex(x => x.id === op.targetId);
        const colIdx = rowIdx < 0 ? cols.findIndex(x => x.id === op.targetId) : -1;

        if (target === wrapper) {
            // Anything else addressed to the table itself is a change to the
            // table as a whole, and the generic path redraws it.
            if (op.op !== "APPEND" || node?.type !== "row") return false;
            const row = node as UiTableRow;
            const idx = row.id == null ? -1 : rows.findIndex(x => x.id === row.id);
            const shown = idx >= 0 ? this.tableRowElement(wrapper, row.id!) : null;
            if (idx >= 0 && shown) {
                // An id the table already has is replaced, so repeated appends stay idempotent.
                const old = rows[idx];
                rows[idx] = row;
                this.redrawTableRow(model, old, row, shown);
            } else {
                if (idx >= 0) rows.splice(idx, 1);
                const wasEmpty = rows.length === 0;
                rows.push(row);
                if (!this.addTableRow(wrapper, model, row, wasEmpty)) return false;
            }
        } else if (rowIdx >= 0) {
            // A row: only its <tr> changes, and in it only the cells that come
            // out different. The other rows keep their elements, and with them
            // what the user typed, the focus and the scroll position.
            const old = rows[rowIdx];
            if (op.op === "REPLACE" && node?.type === "row") {
                rows[rowIdx] = node as UiTableRow;
                this.redrawTableRow(model, old, rows[rowIdx], target);
            } else if (op.op === "MERGE") {
                const merged = Object.assign({}, old, op.attributes ?? {}) as UiTableRow;
                merged.cells = this.cellsKeepingUserInput(old.cells, merged.cells, target);
                rows[rowIdx] = merged;
                this.redrawTableRow(model, old, merged, target);
            } else if (op.op === "REMOVE") {
                rows.splice(rowIdx, 1);
                this.models.delete(op.targetId);
                this.animateLeave(target);
                if (rows.length === 0) this.addTableRow(wrapper, model, null, false);
            } else {
                return false;
            }
        } else if (colIdx >= 0) {
            // A column changes a cell in every row, so the table is redrawn —
            // from a model that holds what the user has entered, so nothing
            // typed into a row is lost to it.
            if (op.op === "REPLACE" && node?.type === "column") cols[colIdx] = node as UiTableColumn;
            else if (op.op === "MERGE") cols[colIdx] = Object.assign({}, cols[colIdx], op.attributes ?? {}) as UiTableColumn;
            else if (op.op === "REMOVE") cols.splice(colIdx, 1);
            else return false;
            model = this.keepUserInput(model as UiNode, {}, wrapper) as UiTable;
            this.withTailChase(wrapper, () => {
                this.morph(wrapper, this.render(model as never), "outerHTML");
            });
        } else {
            // A node inside the table — a field in a row's cell, a button in
            // the header. The element is patched as anywhere else; the table's
            // model learns of it too, or the next row patch or redraw would
            // bring the old node back.
            const at = locateIn(model, op.targetId);
            if (!at) return false;
            if (op.op === "MERGE") {
                const current = heldAt(at) as UiNode;
                const attributes = op.attributes ?? {};
                const merged = this.keepUserInput(Object.assign({}, current, attributes) as UiNode, attributes, target);
                setAt(at, merged);
                this.morph(target, this.render(merged), "outerHTML");
            } else if (op.op === "REPLACE" && node) {
                setAt(at, node);
                this.morph(target, this.render(node as UiNode), "outerHTML");
            } else if (op.op === "REMOVE") {
                if (Array.isArray(at.parent)) at.parent.splice(at.key as number, 1);
                else delete at.parent[at.key as string];
                this.models.delete(op.targetId);
                // As anywhere: an item in a list in a cell takes its <li> along.
                const li = target.closest("li");
                this.animateLeave(li && wrapper.contains(li) ? li : target);
            } else {
                return false;
            }
        }
        // The table's model is the one in its data-node; the model index and
        // the copy of the tree take the patched one too, or a later merge on
        // the table or a snapshot would see the old rows.
        wrapper.setAttribute("data-node", JSON.stringify(model));
        if (wrapper.id) {
            this.models.set(wrapper.id, model as UiNode);
            this.replaceInTree(wrapper.id, model as UiNode);
            this.treeChanged(wrapper.id, op.op);
        }
        return true;
    }

    /** The {@code <tr>} of the row with this id in the table, if it is on the page. */
    private tableRowElement(wrapper: HTMLElement, rowId: string): HTMLElement | null {
        const element = document.getElementById(rowId);
        return element && element.tagName === "TR" && wrapper.contains(element) ? element : null;
    }

    /**
     * Brings a row's {@code <tr>} from {@code before} to {@code after}: each
     * cell is drawn for both, and only the cells that differ are morphed. The
     * whole row is morphed only when its own tag or its number of cells
     * changes, which a row patch on its own does not do.
     */
    private redrawTableRow(table: UiTable, before: UiTableRow, after: UiTableRow, tr: HTMLElement): void {
        const was = tableRowParts(table, before, this);
        const now = tableRowParts(table, after, this);
        const tds = Array.from(tr.children).filter(child => child.tagName === "TD") as HTMLElement[];
        if (was.open !== now.open || tds.length !== now.cells.length || was.cells.length !== now.cells.length) {
            this.morph(tr, `${now.open}${now.cells.join("")}</tr>`, "outerHTML");
            return;
        }
        now.cells.forEach((html, i) => {
            if (html !== was.cells[i]) this.morph(tds[i], html, "outerHTML");
        });
    }

    /**
     * Adds a row's {@code <tr>} at the end of the table's body — or, with
     * {@code row} null, the placeholder of a table that has none left. The
     * placeholder goes when the first row comes. False when the table has no
     * body to add to.
     */
    private addTableRow(wrapper: HTMLElement, table: UiTable, row: UiTableRow | null, wasEmpty: boolean): boolean {
        const tbody = wrapper.querySelector<HTMLElement>(":scope > .sui-table-scroll > table > tbody");
        if (!tbody) return false;
        if (wasEmpty) tbody.querySelector(".sui-table-empty")?.parentElement?.remove();
        // A <tbody> to parse in, because a <tr> outside a table body is not one.
        const holder = document.createElement("tbody");
        holder.innerHTML = row ? renderTableRow(table, row, this) : renderEmptyTableRow(table);
        const tr = holder.firstElementChild;
        if (!tr) return true;
        this.withTailChase(tbody, () => { tbody.appendChild(tr); });
        if (row) this.animateEnter([tr]);
        return true;
    }

    /**
     * The cells of a merged row, with what the user has entered kept where
     * the merge did not say otherwise — the rule {@link #keepUserInput}
     * applies to any MERGE, per cell. A cell the merge left as it was stays
     * the same node, so its {@code <td>} is not redrawn at all; a cell node
     * that changed (a field that got a {@code validationError}) keeps the
     * user's value unless its own {@code value} changed.
     */
    private cellsKeepingUserInput(before: UiTableRow["cells"], after: UiTableRow["cells"], tr: HTMLElement): UiTableRow["cells"] {
        if (!before || !after || before === after) return after;
        const live = this.readUserInput(tr);
        const cells: Record<string, UiNode> = {};
        for (const [key, cell] of Object.entries(after)) {
            const was = before[key] as unknown as Record<string, unknown> | undefined;
            const now = cell as unknown as Record<string, unknown>;
            if (was && JSON.stringify(was) === JSON.stringify(now)) {
                cells[key] = was as unknown as UiNode;
            } else if (live && was && now && was.type === now.type && was.id === now.id) {
                cells[key] = withUserInput(now, live,
                    k => JSON.stringify(was[k]) !== JSON.stringify(now[k])) as UiNode;
            } else {
                cells[key] = cell;
            }
        }
        return cells;
    }

    /**
     * Resolves where an APPENDed {@code tree-node} <li> should land within
     * {@code target}:
     * <ul>
     *   <li>target is the tree container → its root {@code .sui-tree-list};</li>
     *   <li>target is an expandable tree row → its {@code .sui-tree-children}
     *       list (created on the fly when the row has a body but no children
     *       yet, e.g. content-only nodes);</li>
     *   <li>anything else → {@code null}, caller falls back to the target
     *       itself. A collapsed leaf can't grow children this way — REPLACE
     *       the row instead.</li>
     * </ul>
     */
    private treeAppendHost(target: HTMLElement): HTMLElement | null {
        const rootList = target.querySelector<HTMLElement>(":scope > ul.sui-tree-list");
        if (rootList) return rootList;
        const body = target.querySelector<HTMLElement>(":scope > details > .sui-tree-body");
        if (!body) return null;
        let children = body.querySelector<HTMLElement>(":scope > ul.sui-tree-children");
        if (!children) {
            children = document.createElement("ul");
            children.className = "sui-tree-children";
            children.setAttribute("role", "group");
            body.appendChild(children);
        }
        return children;
    }

    private appendListItems(target: HTMLElement, node: { items?: UiListItem[] }): Element[] {
        const ul = target.querySelector("ul");
        if (!ul) return [];
        // Conventional placeholder used by empty-state list rendering:
        // <li data-id="empty">…</li>. Drop it on the first real item.
        const placeholder = ul.querySelector('[data-id="empty"]');
        if (placeholder) placeholder.remove();
        const added: Element[] = [];
        for (const item of (node.items ?? [])) {
            const tmp = document.createElement("ul");
            tmp.innerHTML = this.render(item);
            const first = tmp.firstElementChild;
            if (first) {
                ul.appendChild(first);
                added.push(first);
            }
        }
        return added;
    }

    // ── Loading indicator ─────────────────────────────────────────────────

    /**
     * Replaces the loading indicator implementation. The default draws a
     * subtle overlay on top of the root element with a progress bar; apps
     * with their own loading aesthetic (spinner in the header, branded
     * shimmer, …) replace it here. {@link #showLoading} and
     * {@link #hideLoading} use the new implementation immediately.
     */
    setLoadingIndicator(indicator: LoadingIndicator): this {
        this.loadingIndicator = indicator;
        return this;
    }

    /**
     * Shows the loading indicator. Reference-counted: concurrent dispatches
     * (e.g. an SSE stream over a navigation) increment the counter, only
     * the matching number of {@link #hideLoading} calls hides it. Apps
     * usually don't call this directly — the EventBus does, around every
     * behaviour dispatch.
     */
    showLoading(): void {
        if (!this.rootElement) return;
        this.loadingDepth++;
        if (this.loadingDepth === 1) this.loadingIndicator.show(this.rootElement);
    }

    /** Counterpart to {@link #showLoading}. Safe to call when not loading. */
    hideLoading(): void {
        if (!this.rootElement) return;
        if (this.loadingDepth === 0) return;
        this.loadingDepth--;
        if (this.loadingDepth === 0) this.loadingIndicator.hide(this.rootElement);
    }
}

/**
 * Default loading indicator: lazily attaches a {@code .sui-loading-overlay}
 * element to the root and toggles a {@code .sui-loading} class on the root
 * to drive the CSS. The overlay itself is a single absolutely-positioned
 * {@code <div>} with a progress bar pseudo-element; the {@code position:
 * relative} requirement on the root is set inline so consumers don't have
 * to remember it in their CSS.
 */
const defaultLoadingIndicator: LoadingIndicator = {
    show(root: HTMLElement) {
        ensureRootIsPositioned(root);
        let overlay = root.querySelector<HTMLElement>(":scope > .sui-loading-overlay");
        if (!overlay) {
            overlay = document.createElement("div");
            overlay.className = "sui-loading-overlay";
            overlay.innerHTML = '<div class="sui-loading-bar"></div>';
            root.appendChild(overlay);
        }
        root.classList.add("sui-loading");
    },
    hide(root: HTMLElement) {
        root.classList.remove("sui-loading");
    },
};

function ensureRootIsPositioned(root: HTMLElement): void {
    const cs = getComputedStyle(root);
    if (cs.position === "static") root.style.position = "relative";
}

// ── HTML escaping ───────────────────────────────────────────────────────────

const HTML_ESCAPE_MAP: Record<string, string> = {
    "&": "&amp;",
    "<": "&lt;",
    ">": "&gt;",
    '"': "&quot;",
    "'": "&#39;",
};

/**
 * Escapes user-supplied data for safe interpolation into HTML element bodies
 * and double-quoted attribute values. The replacement set also covers
 * single quotes, which lets the same helper guard {@code data-*} attributes
 * we emit with single-quoted JSON payloads.
 */
/**
 * The placeholder for a node whose type has no renderer:
 * {@code <div id class="sui-custom-missing" data-type>}. Server rendering
 * writes the same element for a {@code UiCustom} without a template, so the
 * SPA can find it by id and type and re-render it once the type's renderer is
 * registered ({@link SuiRenderer#upgradePlaceholders}).
 */
export function renderMissing(node: { type: string }): string {
    const n = node as { type: string; id?: string; cssClass?: string };
    const id = n.id ? ` id="${escapeHtml(n.id)}"` : "";
    const cls = "sui-custom-missing" + (n.cssClass ? " " + escapeHtml(n.cssClass) : "");
    return `<div${id} class="${cls}" data-type="${escapeHtml(n.type)}"></div>`;
}

export function escapeHtml(value: unknown): string {
    if (value == null) return "";
    return String(value).replace(/[&<>"']/g, ch => HTML_ESCAPE_MAP[ch]!);
}

/**
 * Encodes a {@link UiTrigger} as a single-quoted attribute payload. The
 * returned string contains JSON whose single quotes are HTML-escaped to
 * {@code &#39;}, so it can be embedded inside {@code data-trigger='…'}
 * without breaking the DOM parser.
 */
export function encodeTrigger(trigger: UiTrigger): string {
    return JSON.stringify(trigger).replace(/'/g, "&#39;");
}

// ── Default handlers ────────────────────────────────────────────────────────

/**
 * Wires the standard semantic-ui node types into a renderer. Application code
 * calls this once after construction, then registers its own overrides.
 *
 * <p>Each render function lives in its own file under {@code ./renderers/}.
 * That keeps this module's concern small (registry + dispatcher + utilities)
 * and matches the SSR side, where every node type owns a {@code .hbs}
 * template file under {@code templates/sui/}.
 */
export function installDefaultHandlers(renderer: SuiRenderer): SuiRenderer {
    return renderer
        .register<UiList>("list",                renderList)
        .register<UiListItem>("item",            (item, r) => r.renderItem(item))
        .register<UiTree>("tree",                renderTree)
        .register<UiTreeNode>("tree-node",       renderTreeNode)
        .register<UiMenu>("menu",                renderMenu)
        .register<UiMenuItem>("menu-item",       renderMenuItem)
        .register<UiMenuButton>("menu-button",   renderMenuButton)
        .register<UiForm>("form",                renderForm)
        .register<UiDetail>("detail",            renderDetail)
        .register<UiSection>("section",          renderSection)
        .register<UiSectionEntry>("section-entry", renderSectionEntry)
        .register<UiStack>("stack",              renderStack)
        .register<UiScrollPane>("scrollpane",    renderScrollPane)
        .register<UiIFrame>("iframe",             renderIFrame)
        .register<UiAppShell>("app-shell",       renderAppShell)
        .register<UiTable>("table",              renderTable)
        .register<UiTableColumn>("column",       renderColumn)
        .register<UiTableRow>("row",             renderRow)
        .register<UiHeader>("header",            renderHeader)
        .register<UiText>("text",                renderText)
        // Top-level handlers for nodes that were historically only emitted
        // as sub-elements by their containers (UiForm.fields, UiDetail.links,
        // …). They're addressable as standalone nodes now so cellTemplate
        // can drop a single link / action / field straight into a table
        // cell. Container-internal callers still call the helpers in
        // {@code renderers/shared.ts} which preserves the original markup.
        .register<UiLink>("link",                renderLink)
        .register<UiAction>("action",            renderAction)
        .register<UiActionMenu>("action-menu",   renderActionMenu)
        .register<UiField>("field",              renderField)
        .register<UiFieldGroup>("fieldgroup",    renderFieldGroup)
        .register<UiDialog>("dialog",            renderDialog)
        .register<UiDrawer>("drawer",          renderDrawer)
        .register<UiDrawerGroup>("drawer-group", renderDrawerGroup)
        .register<UiUpload>("upload",            renderUpload)
        .register<UiIcon>("icon",                renderIconNode)
        .register<UiSpinner>("spinner",          renderSpinner)
        .register<UiProgress>("progress",        renderProgress)
        // How each of them describes itself in a snapshot. Only the types
        // whose content needs reading: the rest is covered by the general
        // rules (words, then every child node).
        .registerOutline<UiField>("field",            outlineField)
        .registerOutline<UiAction>("action",          outlineAction)
        .registerOutline<UiActionMenu>("action-menu", outlineActionMenu)
        .registerOutline<UiMenuButton>("menu-button", outlineMenuButton)
        .registerOutline<UiMenuItem>("menu-item",     outlineMenuItem)
        .registerOutline<UiList>("list",              outlineList)
        .registerOutline<UiTable>("table",            outlineTable)
        .registerOutline<UiDrawer>("drawer",          outlineDrawer)
        .registerOutline<UiDrawerGroup>("drawer-group", outlineDrawerGroup);
}

/** Convenience: a fresh renderer pre-loaded with the default handlers. */
export function createDefaultRenderer(): SuiRenderer {
    return installDefaultHandlers(new SuiRenderer());
}

// ── Morpher ─────────────────────────────────────────────────────────────────
//
// The renderer delegates every DOM swap (mount + REPLACE/CLEAR patch ops) to
// a Morpher function so it can be swapped at runtime. The default loads
// Idiomorph from a CDN lazily; until that resolves, the fallback below uses
// plain innerHTML / outerHTML replacement (functionally identical, just
// without focus / scroll / animation preservation).

/**
 * Merges {@code newContent} (a rendered HTML string) into {@code target}.
 * {@code mode} chooses whether the target itself is replaced
 * ({@code "outerHTML"}, used by REPLACE patches) or only its children
 * ({@code "innerHTML"}, used by mount and CLEAR).
 */
/**
 * Reads the values a user has entered in the controls below an element, keyed
 * by field id — what the element would submit. See {@link SuiRenderer#setInputReader}.
 */
export type InputReader = (root: HTMLElement) => Record<string, unknown>;

export type Morpher = (target: HTMLElement, newContent: string, mode: "innerHTML" | "outerHTML") => void;

/** Fallback morpher: plain string assignment. Used before Idiomorph loads. */
const innerHtmlMorpher: Morpher = (target, newContent, mode) => {
    if (mode === "outerHTML") target.outerHTML = newContent;
    else                      target.innerHTML = newContent;
};

/** Shape we expect from the Idiomorph ESM module. */
interface IdiomorphLib {
    morph(
        target: Node,
        newContent: string | Node,
        opts?: {
            morphStyle?: "outerHTML" | "innerHTML";
            ignoreActiveValue?: boolean;
            callbacks?: {
                beforeAttributeUpdated?: (
                    attributeName: string,
                    node: Element,
                    mutationType: "update" | "remove",
                ) => boolean | void;
            };
        },
    ): void;
}

const IDIOMORPH_URL = "https://cdn.jsdelivr.net/npm/idiomorph@0.7.4/+esm";

/**
 * Builds a Morpher that delegates to a resolved Idiomorph instance.
 *
 * <p>Two pieces of user-owned state are protected from server re-renders:
 * the focused control the user is typing into or choosing in — a text-like
 * input, a textarea, a select, a contenteditable (see {@link isEditing}) —
 * and the open/closed state of any {@code <details data-sui-client-collapse>}
 * (via {@code beforeAttributeUpdated}). The latter lets live-updating cards —
 * tool calls, sub-agent activity — keep whatever the user manually expanded or
 * collapsed, instead of snapping back to the server's idea of {@code open} on
 * every streaming patch.
 */
function idiomorphMorpher(lib: IdiomorphLib): Morpher {
    return (target, newContent, mode) => {
        lib.morph(target, newContent, {
            morphStyle: mode,
            // Don't clobber what the user is currently typing — the
            // server's view of the form value is, by definition, stale
            // while the user is still editing. Decided per morph, and only
            // for a control that is actually being edited: Idiomorph skips
            // the focused element's children as well as its value, and a
            // clicked button keeps focus, so a blanket `true` left the button
            // that fired a patch with its old label and icon.
            ignoreActiveValue: isEditing(document.activeElement),
            callbacks: {
                beforeAttributeUpdated: (attributeName, node) => {
                    // Leave the `open` attribute alone on client-controlled
                    // <details>: its expand/collapse is owned by the user, not
                    // the server. Returning false tells Idiomorph to skip it.
                    if (attributeName === "open"
                        && node.hasAttribute("data-sui-client-collapse")) {
                        return false;
                    }
                    return undefined;
                },
            },
        });
    };
}

/**
 * True when {@code el} holds input the user is in the middle of giving —
 * the only focused element whose server-side value is stale by definition.
 *
 * <p>Buttons are the case this exists for: they keep focus after a click and
 * have nothing to protect. Checkboxes and radios are left out too — once their
 * change has made a round-trip, {@code checked} is the server's answer, not
 * something still being typed.
 */
function isEditing(el: Element | null): boolean {
    if (!el || el === document.body) return false;
    if (el instanceof HTMLTextAreaElement || el instanceof HTMLSelectElement) return true;
    if (el instanceof HTMLInputElement) {
        return !["button", "submit", "reset", "checkbox", "radio", "file", "image", "hidden"]
            .includes(el.type);
    }
    return (el as HTMLElement).isContentEditable === true;
}

/**
 * Heuristic: "is the user looking at the bottom of this container right
 * now?". Used by the APPEND patch op to decide whether to chase the tail
 * (chat-message arrived, user was already at the bottom) or hold position
 * (user scrolled up to read older messages, leave them where they are).
 */
function isAtBottom(el: HTMLElement, thresholdPx = 40): boolean {
    return el.scrollHeight - el.scrollTop - el.clientHeight <= thresholdPx;
}

/**
 * Returns the element that actually scrolls vertically for the given
 * append target. If the target itself has overflow-y, that's the answer;
 * otherwise we look for the first descendant that does. Used so a UiList
 * whose inner {@code <ul>} is the scroll container still gets
 * tail-chased correctly when items are appended into the {@code <ul>}.
 *
 * <p>Note we check {@code overflow-y} (the CSS rule) rather than
 * {@code scrollHeight > clientHeight} (the dynamic state). The latter
 * would return {@code null} for an empty container that's about to
 * receive its first item — exactly the case we need to handle for the
 * very first chat message.
 */
function findScroller(el: HTMLElement): HTMLElement | null {
    if (canScrollVertically(el)) return el;
    const candidates = Array.from(el.querySelectorAll<HTMLElement>("*"));
    for (const c of candidates) {
        if (canScrollVertically(c)) return c;
    }
    return null;
}

/**
 * Walks up the DOM from {@code el} until a vertically-scrollable element
 * is found. Used by the REPLACE patch op: the patch target itself (a chat
 * message, say) is never scrollable, but its scrolling ancestor
 * (the message list's {@code <ul>}) is the one we need to chase.
 */
function ancestorScroller(el: HTMLElement): HTMLElement | null {
    let cur: HTMLElement | null = el.parentElement;
    while (cur && cur !== document.body) {
        if (canScrollVertically(cur)) return cur;
        cur = cur.parentElement;
    }
    return null;
}

function canScrollVertically(el: HTMLElement): boolean {
    const overflowY = getComputedStyle(el).overflowY;
    return overflowY === "auto" || overflowY === "scroll" || overflowY === "overlay";
}

/**
 * Brings a node up to the shape the renderers and the copy of the tree work
 * with, in place. Two things from before every addressable thing was a node:
 * a list's rows without {@code type} become {@code "item"}s, and an item's
 * {@code collapseSummaryId} becomes a text node with that id — so REMOVE,
 * REPLACE and MERGE find them in the copy by the same rule as everything
 * else, and nothing downstream has to know either spelling existed.
 */
function adopt(node: Record<string, unknown>): void {
    if (node.type === "list") typeEach(node.items, "item");
    else if (node.type === "item" && typeof node.collapseSummaryId === "string" && node.collapseSummaryId
        && !isNodeLike(node.collapseSummaryNode)) {
        node.collapseSummaryNode = { type: "text", id: node.collapseSummaryId, text: node.collapseSummary ?? "" };
    }
    // A button bar written by hand, without types: buttons, as it always was.
    typeEach(node.actions, "action");
    if (node.type === "field" && typeof node.trailing === "object" && node.trailing !== null) typeEach([node.trailing], "action");
}

/** Gives every object in the array that has no type this one. */
function typeEach(values: unknown, type: string): void {
    if (!Array.isArray(values)) return;
    for (const value of values) {
        if (value != null && typeof value === "object" && !Array.isArray(value)
            && typeof (value as { type?: unknown }).type !== "string") {
            (value as { type: string }).type = type;
        }
    }
}

/** Whether a value is a node: an object that says what type it is. */
function isNodeLike(value: unknown): value is Record<string, unknown> {
    return value != null && typeof value === "object" && !Array.isArray(value)
        && typeof (value as { type?: unknown }).type === "string";
}

/** What a located entry currently holds. */
function heldAt(at: { parent: Record<string, unknown> | unknown[]; key: string | number }): unknown {
    return Array.isArray(at.parent) ? at.parent[at.key as number] : at.parent[at.key as string];
}

/** Whether a value is the node with this id. */
function isNodeWithId(value: unknown, id: string): boolean {
    return isNodeLike(value) && (value as { id?: unknown }).id === id;
}

/**
 * {@code node} with {@code live} — the user's input, field id → value —
 * written into its editable fields, except where {@code replacedByMerge} says
 * the merge itself supplies that part (checked on {@code node}'s own keys
 * only). Copy on write: nodes without a field whose value changes come back
 * as they were. {@code picks} are the suggestions the user has picked, per
 * field id: a field with {@code suggest} gets them added to its options, since
 * their labels are known on the page only.
 */
type SuggestPicks = Map<string, Array<{ value: string; label: string }>>;
const NO_PICKS: SuggestPicks = new Map();
function withUserInput(node: unknown, live: Record<string, unknown>, replacedByMerge: (key: string) => boolean,
                       picks: SuggestPicks = NO_PICKS): unknown {
    if (node == null || typeof node !== "object") return node;
    if (Array.isArray(node)) {
        let changed = false;
        const out = node.map(child => {
            const next = withUserInput(child, live, () => false, picks);
            if (next !== child) changed = true;
            return next;
        });
        return changed ? out : node;
    }
    const record = node as Record<string, unknown>;
    let copy: Record<string, unknown> | null = null;
    if (record.type === "field" && typeof record.id === "string" && record.editable === true
        && record.fieldType !== "FILE" && Object.prototype.hasOwnProperty.call(live, record.id)
        && !replacedByMerge("value")) {
        copy = { ...record, value: live[record.id] };
        const shown = record.suggest && !replacedByMerge("options") ? picks.get(record.id) : undefined;
        if (shown && shown.length > 0) {
            const known = Array.isArray(record.options) ? record.options as Array<{ value?: string }> : [];
            const added = shown.filter(p => !known.some(o => o?.value === p.value));
            if (added.length > 0) copy.options = [...known, ...added];
        }
    }
    for (const [key, value] of Object.entries(record)) {
        if (value == null || typeof value !== "object" || replacedByMerge(key)) continue;
        const next = withUserInput(value, live, () => false, picks);
        if (next !== value) (copy ??= { ...record })[key] = next;
    }
    return copy ?? node;
}

/**
 * Where the node with this id sits inside a table's model, below its rows,
 * header and actions. Not in its columns or row actions: those are templates,
 * drawn once per row under ids of their own.
 */
function locateIn(table: UiTable, id: string): { parent: Record<string, unknown> | unknown[]; key: string | number } | null {
    const walk = (value: unknown): { parent: Record<string, unknown> | unknown[]; key: string | number } | null => {
        if (value == null || typeof value !== "object") return null;
        const entries: Array<[string | number, unknown]> = Array.isArray(value)
            ? value.map((child, i) => [i, child])
            : Object.entries(value as Record<string, unknown>)
                .filter(([key]) => value !== table || (key !== "columns" && key !== "rowActions"));
        for (const [key, child] of entries) {
            if (isNodeWithId(child, id)) return { parent: value as Record<string, unknown> | unknown[], key };
            const hit = walk(child);
            if (hit) return hit;
        }
        return null;
    };
    return walk(table);
}

/** Puts a node where {@link locateIn} found the old one. */
function setAt(at: { parent: Record<string, unknown> | unknown[]; key: string | number }, node: unknown): void {
    if (Array.isArray(at.parent)) at.parent[at.key as number] = node;
    else at.parent[at.key as string] = node;
}
