import type { SuiRenderer } from "@mindconnect-ai/mc-semantic-ui-core";

// The helpers below are inlined (not imported from the core bundle) so the
// compiled extension.js has NO runtime import of /sui/renderer.js. That keeps
// the bundle portable: it works from a CDN or under a path prefix, where an
// absolute /sui/ import would resolve against the wrong origin. The `import
// type` above is erased at compile time. Same trick as the kanban extension.
const HTML_ESCAPE: Record<string, string> =
    { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" };
function esc(value: unknown): string {
    if (value == null) return "";
    return String(value).replace(/[&<>"']/g, ch => HTML_ESCAPE[ch]!);
}

/** A trigger as the core defines it; only what the map needs to carry. */
interface Trigger {
    url?: string;
    method?: string;
    behavior?: string;
    payload?: string;
    handler?: string;
    [key: string]: unknown;
}

/** The node-level events every UiNode may carry — mirrors renderers/util.ts `evt()`. */
interface NodeEvents {
    onClick?: Trigger; onDblClick?: Trigger; onHover?: Trigger;
    onLeave?: Trigger; onChange?: Trigger; onInput?: Trigger;
}

interface NodeBase extends NodeEvents {
    id: string;
    title?: string;
    cssClass?: string;
    display?: "HIDDEN" | "BLANK" | string;
}

/** Wire shape of `mindmap` — mirrors UiMindmap.java. */
export interface UiMindmapWire extends NodeBase {
    type: "mindmap";
    nodes?: UiMindmapNodeWire[];
    onMove?: Trigger;
    onToggle?: Trigger;
    /** Fired for a node typed into the map; without it nothing can be added. */
    onAdd?: Trigger;
    /** Fired for a title changed in place; without it titles are not edited in the map. */
    onRename?: Trigger;
    readOnly?: boolean;
    /** `BALANCED` puts a node at the top in the middle, its branches to both sides. */
    layout?: "RIGHT" | "BALANCED";
}

/** Wire shape of `mindmap-node` — mirrors UiMindmapNode.java. */
export interface UiMindmapNodeWire extends NodeBase {
    type: "mindmap-node";
    description?: string;
    badge?: string;
    tags?: string[];
    color?: string;
    children?: UiMindmapNodeWire[];
    collapsed?: boolean;
    locked?: boolean;
    /** In a balanced map, the side of the middle node a first-level branch stands on. */
    side?: "LEFT" | "RIGHT";
    /** What opens the node's details: a "…" button on it, and a right click. */
    onDetails?: Trigger;
}

/** One branch's journey, as the map reports it. */
export interface MindmapMove {
    /** The id of the node that was moved, with everything under it. */
    node: string;
    /** The parent it left; empty for the top of the map. */
    from: string;
    /** The parent it landed under; empty for the top of the map. */
    to: string;
    /**
     * Its new position among that parent's children, zero-based. Under a node
     * in the middle of a balanced map the right side counts first, then the left.
     */
    index: number;
    /** In a balanced map, the side of the middle node it landed on; empty anywhere else. */
    side: "" | "left" | "right";
}

/** A branch folded or opened, as the map reports it. */
export interface MindmapToggle {
    node: string;
    collapsed: boolean;
}

/** A node typed into the map, as the map reports it. */
export interface MindmapAdd {
    /** What was typed. */
    title: string;
    /** The parent it was typed under; empty for the top of the map. */
    to: string;
    /** Its position among that parent's children, counted as in {@link MindmapMove}. */
    index: number;
    /** In a balanced map, the side of the middle node it was typed on; empty anywhere else. */
    side: "" | "left" | "right";
}

/** A title changed in place, as the map reports it. */
export interface MindmapRename {
    node: string;
    title: string;
}

/** What the map needs of an event bus: `SuiEventBus` fits, so does a stand-in. */
export interface MindmapBus {
    dispatch(trigger: Trigger, sourceElement?: HTMLElement): Promise<void>;
}

// ── Markup ──────────────────────────────────────────────────────────────────
// The two renderers below and the two Handlebars templates under
// templates/sui/ produce the same bytes; the parity test holds them to it.

/** `cls()` from the core: base class + own classes, `display` as a marker. */
function cls(base: string, node: NodeBase): string {
    const marker = node.display === "HIDDEN" ? "sui-hidden"
        : node.display === "BLANK" ? "sui-blank" : null;
    const own = (node.cssClass ?? "")
        .split(/\s+/)
        .filter(token => token && token !== "sui-hidden" && token !== "sui-blank")
        .join(" ");
    const parts = [base];
    if (own) parts.push(esc(own));
    if (marker) parts.push(marker);
    return parts.join(" ");
}

/** `encodeTrigger()` from the core: JSON in a single-quoted attribute. */
function encodeTrigger(trigger: Trigger): string {
    return JSON.stringify(trigger).replace(/'/g, "&#39;");
}

/** `evt()` from the core: the node's triggers as `data-sui-on-*` attributes. */
function evt(node: NodeEvents): string {
    const all: Array<[string, Trigger | undefined]> = [
        ["click", node.onClick], ["dblclick", node.onDblClick],
        ["hover", node.onHover], ["leave", node.onLeave],
        ["change", node.onChange], ["input", node.onInput],
    ];
    return all.filter(([, t]) => !!t)
        .map(([name, t]) => ` data-sui-on-${name}='${encodeTrigger(t!)}'`).join("");
}

/**
 * Plain colour syntax — a hex value, a name, rgb()/hsl() with numbers in it,
 * or var(--name). A `color` that is anything else, in particular a value with
 * a semicolon that would add declarations of its own to the style attribute
 * (`red;background:url(…)`), is dropped. The same pattern as CssColor.java.
 */
const SAFE_COLOR = /^(?:#[0-9a-fA-F]{3,8}|[a-zA-Z]{1,32}|(?:rgb|rgba|hsl|hsla)\([0-9.,% \/+-]{1,64}\)|var\(--[a-zA-Z0-9_-]{1,64}\))$/;
export function safeColor(color: string | undefined): string | undefined {
    return color != null && SAFE_COLOR.test(color) ? color : undefined;
}

function accent(color: string | undefined): string {
    const c = safeColor(color);
    return c ? ` style="--sui-mindmap-accent:${esc(c)}"` : "";
}

/**
 * A top node's children shared out to its two sides, as UiMindmap.getCenters()
 * does it: a child's own `side` holds; of the rest the first half goes right.
 */
export function sides(children: UiMindmapNodeWire[]): { left: UiMindmapNodeWire[]; right: UiMindmapNodeWire[] } {
    const undecided = children.filter(c => c.side == null).length;
    const toTheRight = Math.floor((undecided + 1) / 2);
    const left: UiMindmapNodeWire[] = [];
    const right: UiMindmapNodeWire[] = [];
    let seen = 0;
    for (const child of children) {
        const side = child.side ?? (seen++ < toTheRight ? "RIGHT" : "LEFT");
        (side === "LEFT" ? left : right).push(child);
    }
    return { left, right };
}

export function renderMindmap(node: UiMindmapWire, r: SuiRenderer): string {
    const balanced = node.layout === "BALANCED";
    const nodes = (node.nodes ?? []).map(n => balanced ? renderItem(n, r, true) : r.render(n as never)).join("");
    const readOnly = node.readOnly ? ` data-readonly=""` : "";
    const move = node.onMove ? ` data-move-trigger='${encodeTrigger(node.onMove)}'` : "";
    const toggle = node.onToggle ? ` data-toggle-trigger='${encodeTrigger(node.onToggle)}'` : "";
    const add = node.onAdd ? ` data-add-trigger='${encodeTrigger(node.onAdd)}'` : "";
    const rename = node.onRename ? ` data-rename-trigger='${encodeTrigger(node.onRename)}'` : "";
    return `<sui-mindmap class="${cls(balanced ? "sui-mindmap is-balanced" : "sui-mindmap", node)}"${evt(node)} id="${esc(node.id)}" data-sui="mindmap"${readOnly}${move}${toggle}${add}${rename}>`
        + `<ul class="sui-mindmap-branch sui-mindmap-roots" role="tree">${nodes}</ul></sui-mindmap>`;
}

export function renderMindmapNode(node: UiMindmapNodeWire, r: SuiRenderer): string {
    return renderItem(node, r, false);
}

/** One node with its branches; as the middle of a balanced map when `center`. */
function renderItem(node: UiMindmapNodeWire, r: SuiRenderer, center: boolean): string {
    const id = esc(node.id);
    const children = node.children ?? [];
    const branch = children.length > 0;
    const collapsed = !!node.collapsed;
    const expanded = branch ? ` aria-expanded="${collapsed ? "false" : "true"}"` : "";
    const draggable = node.locked ? "" : ` draggable="true"`;
    const badge = node.badge ? `<span class="sui-mindmap-node-badge">${esc(node.badge)}</span>` : "";
    const details = node.onDetails ? ` data-details-trigger='${encodeTrigger(node.onDetails)}'` : "";
    const more = node.onDetails ? `<button class="sui-mindmap-more" type="button" aria-label="Details">…</button>` : "";
    const desc = node.description ? `<p class="sui-mindmap-node-desc">${esc(node.description)}</p>` : "";
    const tags = node.tags && node.tags.length > 0
        ? `<ul class="sui-mindmap-node-tags">${node.tags.map(t => `<li class="sui-mindmap-node-tag">${esc(t)}</li>`).join("")}</ul>`
        : "";
    const list = (nodes: UiMindmapNodeWire[], left: boolean) => nodes.length === 0 ? ""
        : `<ul class="sui-mindmap-branch${left ? " is-left" : ""}" role="group">${nodes.map(c => r.render(c as never)).join("")}</ul>`;
    const shared = center ? sides(children) : { left: [], right: children };
    const toggle = branch
        ? `<button class="sui-mindmap-toggle" type="button" aria-label="${collapsed ? "Expand" : "Collapse"}">${children.length}</button>`
        : "";
    const under = toggle + list(shared.right, false);
    return `<li class="sui-mindmap-item${center ? " is-center" : ""}${collapsed ? " is-collapsed" : ""}" id="${id}" data-sui="mindmap-node" data-id="${id}" role="treeitem"${expanded}>`
        + list(shared.left, true)
        + `<div class="${cls("sui-mindmap-node", node)}"${evt(node)}${draggable}${accent(node.color)}${details}>`
        + `<div class="sui-mindmap-node-head"><span class="sui-mindmap-node-title">${esc(node.title)}</span>${badge}${more}</div>${desc}${tags}</div>`
        + `${under}</li>`;
}

// ── The triggers ────────────────────────────────────────────────────────────

/**
 * The trigger to fire for a move: the map's `onMove` with `{node}`, `{from}`,
 * `{to}` and `{index}` filled in wherever its URL carries them — the same
 * render-time substitution a table applies to `{id}`, done at drop time.
 */
export function moveTrigger(template: Trigger, move: MindmapMove): Trigger {
    const url = (template.url ?? "")
        .replace(/\{node\}/g, encodeURIComponent(move.node))
        .replace(/\{from\}/g, encodeURIComponent(move.from))
        .replace(/\{to\}/g, encodeURIComponent(move.to))
        .replace(/\{index\}/g, String(move.index))
        .replace(/\{side\}/g, move.side);
    return { ...template, url };
}

/** The trigger to fire for a fold: `onToggle` with `{node}` and `{collapsed}` filled in. */
export function toggleTrigger(template: Trigger, toggle: MindmapToggle): Trigger {
    const url = (template.url ?? "")
        .replace(/\{node\}/g, encodeURIComponent(toggle.node))
        .replace(/\{collapsed\}/g, String(toggle.collapsed));
    return { ...template, url };
}

/** The trigger to fire for a node typed in: `onAdd` with `{title}`, `{to}`, `{index}` and `{side}` filled in. */
export function addTrigger(template: Trigger, add: MindmapAdd): Trigger {
    const url = (template.url ?? "")
        .replace(/\{title\}/g, encodeURIComponent(add.title))
        .replace(/\{to\}/g, encodeURIComponent(add.to))
        .replace(/\{index\}/g, String(add.index))
        .replace(/\{side\}/g, add.side);
    return { ...template, url };
}

/** The trigger to fire for a new title: `onRename` with `{node}` and `{title}` filled in. */
export function renameTrigger(template: Trigger, rename: MindmapRename): Trigger {
    const url = (template.url ?? "")
        .replace(/\{node\}/g, encodeURIComponent(rename.node))
        .replace(/\{title\}/g, encodeURIComponent(rename.title));
    return { ...template, url };
}

/** Where a node dragged over another would land, by how far down that node the pointer is. */
export type DropPlace = "before" | "into" | "after";

/**
 * The upper quarter of a node is "before it", the lower quarter "after it",
 * the middle "into it". A node at the top of the map has no siblings to stand
 * between in the same sense, but the rule is the same: the roots are a list.
 */
export function dropPlace(offsetY: number, height: number): DropPlace {
    if (height <= 0) return "into";
    const part = offsetY / height;
    return part < 0.25 ? "before" : part > 0.75 ? "after" : "into";
}

// ── Folding and dragging ────────────────────────────────────────────────────

let bus: MindmapBus | null = null;

/**
 * Registers the two node types on a renderer and, in a browser, defines the
 * `<sui-mindmap>` element that folds a map's branches and lets them be
 * dragged.
 *
 * <p>Pass the app's event bus so a drop fires the map's `onMove` trigger
 * through it (busy state, error handling and the response's patch all come
 * for free). Without one the map still emits `sui-mindmap-move` and
 * `sui-mindmap-toggle` events, for an app that wants to handle them itself.
 *
 * <p>Scoped to the renderer you pass in; the custom element is defined once
 * per page.
 */
export function install(renderer: SuiRenderer, options: { bus?: MindmapBus } = {}): void {
    renderer.register<UiMindmapWire>("mindmap", renderMindmap);
    renderer.register<UiMindmapNodeWire>("mindmap-node", renderMindmapNode);
    if (options.bus) bus = options.bus;
    defineElement();
}

const ITEM = ".sui-mindmap-item";
const NODE = ".sui-mindmap-node";
const BRANCH = ".sui-mindmap-branch";
const TOGGLE = ".sui-mindmap-toggle";
const MORE = ".sui-mindmap-more";
const TITLE = ".sui-mindmap-node-title";
const MARKS = ["is-drop-before", "is-drop-into", "is-drop-after"];

/** The drag in progress: the branch by id (a re-render may swap the element) and where it started. */
interface DragState {
    node: string;
    from: string;
    index: number;
}

/**
 * What an editor keeps of a map between two drawings of it, by the map's id:
 * the server answers a change with the map drawn anew, often as a new
 * element, and the selection has to be on it again — on the node just typed,
 * whose id only the server knows.
 */
interface Kept {
    selected?: string;
    /** A node typed in and sent: where it was put, and what to do once it is there. */
    pending?: { parent: string; index: number; title: string; then: "" | "child" };
    /** The map had the keyboard before it was drawn anew. */
    focus?: boolean;
}
const kept = new Map<string, Kept>();
function keptOf(mapId: string): Kept {
    let state = kept.get(mapId);
    if (!state) { state = {}; kept.set(mapId, state); }
    return state;
}

/** What is folded in a map, by node id; kept for the life of the tab. */
function remembered(mapId: string): Record<string, boolean> {
    try {
        return JSON.parse(sessionStorage.getItem("sui-mindmap:" + mapId) ?? "{}") as Record<string, boolean>;
    } catch {
        return {};
    }
}

function remember(mapId: string, node: string, collapsed: boolean): void {
    try {
        const all = remembered(mapId);
        all[node] = collapsed;
        sessionStorage.setItem("sui-mindmap:" + mapId, JSON.stringify(all));
    } catch {
        // No storage (private mode, a sandboxed frame): the fold lasts until the next render.
    }
}

/**
 * Defines `<sui-mindmap>` — once per page, and only where there is a DOM to
 * define it in. The class lives inside so the module imports cleanly on a
 * server that renders the same markup with no `HTMLElement` in sight.
 */
function defineElement(): void {
    if (typeof HTMLElement === "undefined" || typeof customElements === "undefined") return;
    if (customElements.get("sui-mindmap")) return;

    /**
     * A map whose branches fold and move. Listeners sit on the map itself, so
     * nodes a patch re-renders need no re-wiring; and a map the morpher
     * replaces wholesale is a new element, wired by its own
     * `connectedCallback` — which also folds again what was folded before.
     */
    class SuiMindmapElement extends HTMLElement {
        private drag: DragState | null = null;
        private wired = false;

        connectedCallback(): void {
            this.restore();
            this.resume();
            if (this.wired) return;
            this.wired = true;
            this.addEventListener("click", e => this.onClick(e));
            this.addEventListener("dblclick", e => this.onDblClick(e));
            this.addEventListener("contextmenu", e => this.onContextMenu(e));
            this.addEventListener("keydown", e => this.onKeyDown(e));
            this.addEventListener("dragstart", e => this.onDragStart(e));
            this.addEventListener("dragover", e => this.onDragOver(e));
            this.addEventListener("dragleave", e => this.onDragLeave(e));
            this.addEventListener("drop", e => this.onDrop(e));
            this.addEventListener("dragend", () => this.onDragEnd());
        }

        private get readOnly(): boolean { return this.hasAttribute("data-readonly"); }

        /**
         * The element an event happened on. A drag that starts on selected
         * text reports the text, not the element around it.
         */
        private static elementOf(target: EventTarget | null): Element | null {
            if (target instanceof Element) return target;
            return target instanceof Node ? target.parentElement : null;
        }

        private itemOf(target: EventTarget | null): HTMLElement | null {
            const el = SuiMindmapElement.elementOf(target)?.closest<HTMLElement>(ITEM) ?? null;
            return el && this.contains(el) ? el : null;
        }

        private nodeOf(target: EventTarget | null): HTMLElement | null {
            const el = SuiMindmapElement.elementOf(target)?.closest<HTMLElement>(NODE) ?? null;
            return el && this.contains(el) ? el : null;
        }

        private item(id: string): HTMLElement | null {
            return this.querySelector<HTMLElement>(`${ITEM}[data-id="${CSS.escape(id)}"]`);
        }

        /** The id of the node an item hangs under; empty at the top of the map. */
        private parentId(item: HTMLElement): string {
            const above = item.parentElement?.closest<HTMLElement>(ITEM);
            return above && this.contains(above) ? above.dataset.id ?? above.id : "";
        }

        // ── folding ─────────────────────────────────────────────────────────

        /** Folds again what was folded in this tab before the map was drawn anew. */
        private restore(): void {
            const all = remembered(this.id);
            for (const [node, collapsed] of Object.entries(all)) {
                const item = this.item(node);
                if (item && item.querySelector(`:scope > ${BRANCH}`)) this.fold(item, collapsed);
            }
        }

        private fold(item: HTMLElement, collapsed: boolean): void {
            item.classList.toggle("is-collapsed", collapsed);
            item.setAttribute("aria-expanded", collapsed ? "false" : "true");
            item.querySelector(`:scope > ${TOGGLE}`)?.setAttribute("aria-label", collapsed ? "Expand" : "Collapse");
        }

        private onClick(e: MouseEvent): void {
            if (e.target instanceof Element && e.target.closest(".sui-mindmap-input")) return;
            const more = e.target instanceof Element ? e.target.closest<HTMLElement>(MORE) : null;
            if (more && this.contains(more)) {
                e.preventDefault();
                e.stopPropagation();
                const item = this.itemOf(more);
                if (item) { this.select(item); this.details(item); }
                return;
            }
            const toggle = e.target instanceof Element ? e.target.closest<HTMLElement>(TOGGLE) : null;
            if (!toggle || !this.contains(toggle)) {
                // A click picks a node; what the node's own onClick does is the bus's business.
                const node = this.nodeOf(e.target);
                const item = node ? this.itemOf(node) : null;
                if (item && !item.classList.contains("is-new")) this.select(item);
                return;
            }
            const item = this.itemOf(toggle);
            if (!item) return;
            // The toggle folds; it is not a click on the node beside it.
            e.preventDefault();
            e.stopPropagation();
            const change: MindmapToggle = {
                node: item.dataset.id ?? item.id,
                collapsed: !item.classList.contains("is-collapsed"),
            };
            this.fold(item, change.collapsed);
            remember(this.id, change.node, change.collapsed);
            this.dispatchEvent(new CustomEvent<MindmapToggle>("sui-mindmap-toggle", { detail: change, bubbles: true, composed: true }));
            const raw = this.getAttribute("data-toggle-trigger");
            if (!raw || !bus) return;
            try { void bus.dispatch(toggleTrigger(JSON.parse(raw) as Trigger, change)); }
            catch (err) { console.error("sui-mindmap: bad data-toggle-trigger JSON", err, raw); }
        }

        // ── picking a node, and its details ─────────────────────────────────

        private get selected(): HTMLElement | null {
            return this.querySelector<HTMLElement>(`${ITEM}.is-selected`);
        }

        private select(item: HTMLElement, focus = true): void {
            this.querySelectorAll(`${ITEM}.is-selected`).forEach(el => el.classList.remove("is-selected"));
            item.classList.add("is-selected");
            const state = keptOf(this.id);
            state.selected = item.dataset.id ?? item.id;
            if (focus) {
                state.focus = true;
                if (!this.hasAttribute("tabindex")) this.setAttribute("tabindex", "0");
                // On the map itself, not on a button in it: that is where its keys are heard.
                if (!(document.activeElement instanceof HTMLInputElement && this.contains(document.activeElement))) {
                    this.focus({ preventScroll: true });
                }
            }
            item.querySelector<HTMLElement>(`:scope > ${NODE}`)?.scrollIntoView?.({ block: "nearest", inline: "nearest" });
        }

        /**
         * After the map was drawn: the keyboard is on it again if it was, and
         * the selection is where it was — or on the node that was just typed
         * in, which is then also where the next one goes.
         */
        resume(): void {
            if (!this.hasAttribute("tabindex")) this.setAttribute("tabindex", "0");
            // Something is being typed: nothing may take the keyboard from it.
            if (this.querySelector(".sui-mindmap-input")) return;
            const state = keptOf(this.id);
            const pending = state.pending;
            // Still on the screen as typed: the answer has not been drawn yet.
            if (pending && this.querySelector(`${ITEM}.is-pending`)) return;
            let item: HTMLElement | null = null;
            let arrived = false;
            if (pending) {
                state.pending = undefined;
                const among = this.childrenOf(pending.parent ? this.item(pending.parent) : null);
                const titled = (el: HTMLElement | undefined) =>
                    !!el && el.querySelector(`:scope > ${NODE} ${TITLE}`)?.textContent === pending.title;
                item = titled(among[pending.index]) ? among[pending.index]! : among.filter(titled).pop() ?? null;
                arrived = !!item;
                // Not there: it was refused. Back to where it was typed from.
                if (!item && pending.parent) item = this.item(pending.parent);
            } else if (state.selected) {
                item = this.item(state.selected);
            }
            if (item) this.select(item, false);
            if (state.focus && item) this.focus({ preventScroll: true });
            if (item && arrived && pending?.then === "child") this.startAdd(item, "child");
        }

        /** A node's children in the order the server counts them: the right side first, then the left. */
        private childrenOf(item: HTMLElement | null): HTMLElement[] {
            if (!item) return Array.from(this.querySelectorAll<HTMLElement>(`:scope > .sui-mindmap-roots > ${ITEM}`));
            const right = Array.from(item.querySelectorAll<HTMLElement>(`:scope > ${BRANCH}:not(.is-left) > ${ITEM}`));
            const left = Array.from(item.querySelectorAll<HTMLElement>(`:scope > ${BRANCH}.is-left > ${ITEM}`));
            return right.concat(left);
        }

        private details(item: HTMLElement): void {
            const node = item.querySelector<HTMLElement>(`:scope > ${NODE}`);
            const raw = node?.getAttribute("data-details-trigger");
            if (!node || !raw) return;
            this.dispatchEvent(new CustomEvent<{ node: string }>("sui-mindmap-details",
                { detail: { node: item.dataset.id ?? item.id }, bubbles: true, composed: true }));
            if (!bus) return;
            try { void bus.dispatch(JSON.parse(raw) as Trigger, node); }
            catch (err) { console.error("sui-mindmap: bad data-details-trigger JSON", err, raw); }
        }

        /** A right click — or the menu key, on the selected node — opens a node's details. */
        private onContextMenu(e: MouseEvent): void {
            if (e.target instanceof Element && e.target.closest(".sui-mindmap-input")) return;
            const node = this.nodeOf(e.target);
            const item = node ? this.itemOf(node) : e.target === this ? this.selected : null;
            if (!item || !item.querySelector(`:scope > ${NODE}[data-details-trigger]`)) return;
            e.preventDefault();
            this.select(item);
            this.details(item);
        }

        private onDblClick(e: MouseEvent): void {
            if (e.target instanceof Element && e.target.closest(`${MORE}, ${TOGGLE}, .sui-mindmap-input`)) return;
            const node = this.nodeOf(e.target);
            const item = node ? this.itemOf(node) : null;
            if (item) this.startRename(item);
        }

        // ── the keyboard ────────────────────────────────────────────────────

        private get canAdd(): boolean { return !this.readOnly && this.hasAttribute("data-add-trigger"); }
        private get canRename(): boolean { return !this.readOnly && this.hasAttribute("data-rename-trigger"); }

        private isTop(item: HTMLElement): boolean {
            return !!item.parentElement?.classList.contains("sui-mindmap-roots");
        }

        private onKeyDown(e: KeyboardEvent): void {
            // Keys typed into a field of the map are the field's.
            if (e.target !== this || e.ctrlKey || e.metaKey || e.altKey) return;
            const item = this.selected;
            if (!item) {
                if (e.key.startsWith("Arrow") || e.key === "Enter" || e.key === "Tab" && !e.shiftKey && this.canAdd) {
                    const first = this.querySelector<HTMLElement>(ITEM);
                    if (first) { e.preventDefault(); this.select(first); }
                }
                return;
            }
            const left = !!item.closest(`${BRANCH}.is-left`);
            switch (e.key) {
                case "Tab":
                    if (e.shiftKey || !this.canAdd) return;
                    e.preventDefault();
                    this.startAdd(item, "child");
                    return;
                case "Enter":
                    if (!this.canAdd) return;
                    e.preventDefault();
                    // A node at the top has nothing to stand beside: Enter there starts a branch.
                    this.startAdd(item, this.isTop(item) ? "child" : "sibling");
                    return;
                case "F2":
                    if (!this.canRename) return;
                    e.preventDefault();
                    this.startRename(item);
                    return;
                case "ArrowUp":
                case "ArrowDown": {
                    e.preventDefault();
                    const next = this.beside(item, e.key === "ArrowDown");
                    if (next) this.select(next);
                    return;
                }
                case "ArrowLeft":
                case "ArrowRight": {
                    e.preventDefault();
                    const toLeft = e.key === "ArrowLeft";
                    const center = item.classList.contains("is-center");
                    // Away from the middle is into the branch, towards it is up to the parent.
                    const outward = center || toLeft === left;
                    if (!outward) {
                        const up = item.parentElement?.closest<HTMLElement>(ITEM);
                        if (up && this.contains(up)) this.select(up);
                        return;
                    }
                    const list = item.querySelector<HTMLElement>(
                        `:scope > ${BRANCH}${center && toLeft ? ".is-left" : ":not(.is-left)"}`);
                    const first = list?.querySelector<HTMLElement>(`:scope > ${ITEM}`);
                    if (!first) return;
                    if (item.classList.contains("is-collapsed")) {
                        this.fold(item, false);
                        remember(this.id, item.dataset.id ?? item.id, false);
                    }
                    this.select(first);
                    return;
                }
            }
        }

        /** The node above or below: the next sibling, or the nearest one of the parent's next sibling. */
        private beside(item: HTMLElement, down: boolean): HTMLElement | null {
            const sibling = (down ? item.nextElementSibling : item.previousElementSibling) as HTMLElement | null;
            if (sibling?.matches(ITEM)) return sibling;
            const up = item.parentElement?.closest<HTMLElement>(ITEM);
            if (!up || !this.contains(up) || up.classList.contains("is-center")) return null;
            const uncle = this.beside(up, down);
            if (!uncle) return null;
            const cousins = uncle.classList.contains("is-collapsed") ? [] : this.childrenOf(uncle);
            return cousins.length === 0 ? uncle : down ? cousins[0]! : cousins[cousins.length - 1]!;
        }

        // ── typing a node in, and a new title ───────────────────────────────

        /** A field in a node: Enter keeps what was typed, Escape drops it, leaving it keeps it. */
        private field(value: string, done: (text: string | null, then: "" | "child") => void): HTMLInputElement {
            const input = document.createElement("input");
            input.className = "sui-mindmap-input";
            input.type = "text";
            input.value = value;
            input.setAttribute("aria-label", "Title");
            let over = false;
            const end = (text: string | null, then: "" | "child") => {
                if (over) return;
                over = true;
                done(text, then);
            };
            input.addEventListener("keydown", e => {
                e.stopPropagation();
                if (e.key === "Enter") { e.preventDefault(); end(input.value.trim(), ""); }
                else if (e.key === "Tab" && !e.shiftKey) { e.preventDefault(); end(input.value.trim(), "child"); }
                else if (e.key === "Escape") { e.preventDefault(); end(null, ""); }
            });
            input.addEventListener("blur", () => end(input.value.trim(), ""));
            // A drag that starts in the field would carry the node away.
            input.addEventListener("dragstart", e => { e.preventDefault(); e.stopPropagation(); });
            return input;
        }

        /** Opens a new node for typing: under `ref`, or after it. */
        private startAdd(ref: HTMLElement, where: "child" | "sibling"): void {
            if (!this.canAdd || this.querySelector(".sui-mindmap-input")) return;
            let list: HTMLElement;
            let before: Element | null = null;
            if (where === "child") {
                list = this.branchOf(ref, false);
                if (ref.classList.contains("is-collapsed")) {
                    this.fold(ref, false);
                    remember(this.id, ref.dataset.id ?? ref.id, false);
                }
            } else {
                list = ref.parentElement as HTMLElement;
                before = ref.nextElementSibling;
            }
            const item = document.createElement("li");
            item.className = "sui-mindmap-item is-new";
            item.setAttribute("role", "treeitem");
            const node = document.createElement("div");
            node.className = "sui-mindmap-node";
            const head = document.createElement("div");
            head.className = "sui-mindmap-node-head";
            const input = this.field("", (text, then) => {
                if (!text) {
                    item.remove();
                    this.tidy(list);
                    if (keptOf(this.id).focus) this.focus({ preventScroll: true });
                    return;
                }
                const title = document.createElement("span");
                title.className = "sui-mindmap-node-title";
                title.textContent = text;
                input.replaceWith(title);
                item.classList.remove("is-new");
                item.classList.add("is-pending");
                this.added(item, text, then);
            });
            head.append(input);
            node.append(head);
            item.append(node);
            list.insertBefore(item, before);
            this.tidy(list);
            input.focus();
        }

        private added(item: HTMLElement, title: string, then: "" | "child"): void {
            const list = item.parentElement as HTMLElement;
            const center = list.parentElement?.classList.contains("is-center") ?? false;
            const add: MindmapAdd = {
                title,
                to: this.parentId(item),
                index: this.indexOf(item),
                side: !center ? "" : list.classList.contains("is-left") ? "left" : "right",
            };
            const state = keptOf(this.id);
            state.pending = { parent: add.to, index: add.index, title, then };
            state.focus = true;
            this.focus({ preventScroll: true });
            this.dispatchEvent(new CustomEvent<MindmapAdd>("sui-mindmap-add", { detail: add, bubbles: true, composed: true }));
            const raw = this.getAttribute("data-add-trigger");
            if (!raw || !bus) return;
            let template: Trigger;
            try { template = JSON.parse(raw) as Trigger; }
            catch (err) { console.error("sui-mindmap: bad data-add-trigger JSON", err, raw); return; }
            const mapId = this.id;
            const again = () => {
                // The answer may have replaced the map: go by its id, not by this element.
                const map = document.getElementById(mapId) as (HTMLElement & { resume?: () => void }) | null;
                map?.querySelectorAll(`${ITEM}.is-pending`).forEach(el => {
                    const left = el.parentElement as HTMLElement;
                    el.remove();
                    (map as unknown as SuiMindmapElement).tidy?.(left);
                });
                map?.resume?.();
            };
            void bus.dispatch(addTrigger(template, add), item.querySelector<HTMLElement>(`:scope > ${NODE}`) ?? item)
                .then(again, again);
        }

        /** Turns a node's title into a field. */
        private startRename(item: HTMLElement): void {
            if (!this.canRename || this.querySelector(".sui-mindmap-input")) return;
            const title = item.querySelector<HTMLElement>(`:scope > ${NODE} ${TITLE}`);
            if (!title) return;
            const was = title.textContent ?? "";
            this.select(item);
            const input = this.field(was, text => {
                input.replaceWith(title);
                if (keptOf(this.id).focus) this.focus({ preventScroll: true });
                if (!text || text === was) return;
                title.textContent = text;
                const rename: MindmapRename = { node: item.dataset.id ?? item.id, title: text };
                this.dispatchEvent(new CustomEvent<MindmapRename>("sui-mindmap-rename", { detail: rename, bubbles: true, composed: true }));
                const raw = this.getAttribute("data-rename-trigger");
                if (!raw || !bus) return;
                try {
                    void bus.dispatch(renameTrigger(JSON.parse(raw) as Trigger, rename),
                        item.querySelector<HTMLElement>(`:scope > ${NODE}`) ?? item);
                } catch (err) { console.error("sui-mindmap: bad data-rename-trigger JSON", err, raw); }
            });
            title.replaceWith(input);
            input.focus();
            input.select();
        }

        // ── dragging ────────────────────────────────────────────────────────

        private onDragStart(e: DragEvent): void {
            const node = this.nodeOf(e.target);
            const item = node ? this.itemOf(node) : null;
            if (!node || !item || this.readOnly || node.getAttribute("draggable") !== "true") return;
            this.drag = {
                node: item.dataset.id ?? item.id,
                from: this.parentId(item),
                index: this.indexOf(item),
            };
            item.classList.add("is-dragging");
            if (e.dataTransfer) {
                e.dataTransfer.effectAllowed = "move";
                e.dataTransfer.setData("text/plain", this.drag.node);
            }
        }

        /**
         * Where the dragged branch would go for the pointer where it is: the
         * node it is over and the place there, or the top of the map, or
         * nowhere — over itself or over something in its own branch.
         */
        private target(e: DragEvent): { item: HTMLElement | null; place: DropPlace; left?: boolean } | null {
            const dragged = this.drag ? this.item(this.drag.node) : null;
            if (!dragged) return null;
            const node = this.nodeOf(e.target);
            if (!node) {
                // Over the map itself, between the nodes: the top.
                const over = this.itemOf(e.target);
                return over && dragged.contains(over) ? null : { item: null, place: "into" };
            }
            const item = this.itemOf(node);
            if (!item || dragged.contains(item)) return null;
            const box = node.getBoundingClientRect();
            // The node in the middle of a balanced map takes a branch on the half it is dropped on.
            if (item.classList.contains("is-center")) {
                return { item, place: "into", left: e.clientX < box.left + box.width / 2 };
            }
            return { item, place: dropPlace(e.clientY - box.top, box.height) };
        }

        private mark(target: { item: HTMLElement | null; place: DropPlace; left?: boolean } | null): void {
            this.querySelectorAll(MARKS.map(m => "." + m).join(",")).forEach(el => el.classList.remove(...MARKS));
            this.classList.toggle("is-drop-top", !!target && !target.item);
            if (target?.item) target.item.classList.add("is-drop-" + target.place);
        }

        private onDragOver(e: DragEvent): void {
            if (!this.drag) return;
            const target = this.target(e);
            this.mark(target);
            if (!target) return;
            e.preventDefault();
            if (e.dataTransfer) e.dataTransfer.dropEffect = "move";
        }

        private onDragLeave(e: DragEvent): void {
            // Left the map altogether, not just one node for the next.
            if (e.relatedTarget instanceof Node && this.contains(e.relatedTarget)) return;
            this.mark(null);
        }

        private onDrop(e: DragEvent): void {
            const drag = this.drag;
            const dragged = drag ? this.item(drag.node) : null;
            const target = this.target(e);
            if (!drag || !dragged || !target) return;
            e.preventDefault();
            this.drag = null;
            this.settle(dragged);

            let list: HTMLElement;
            let before: Element | null = null;
            if (!target.item) {
                list = this.querySelector<HTMLElement>(":scope > .sui-mindmap-roots")!;
            } else if (target.place === "into") {
                list = this.branchOf(target.item, !!target.left);
                // Dropped into a folded branch, it would vanish: open it.
                if (target.item.classList.contains("is-collapsed")) {
                    this.fold(target.item, false);
                    remember(this.id, target.item.dataset.id ?? target.item.id, false);
                }
            } else {
                list = target.item.parentElement as HTMLElement;
                before = target.place === "before" ? target.item : target.item.nextElementSibling;
            }
            if (before === dragged) before = dragged.nextElementSibling;
            const left = dragged.parentElement as HTMLElement;
            list.insertBefore(dragged, before);
            this.tidy(left);

            const center = list.parentElement?.classList.contains("is-center") ?? false;
            const move: MindmapMove = {
                node: drag.node,
                from: drag.from,
                to: this.parentId(dragged),
                index: this.indexOf(dragged),
                side: !center ? "" : list.classList.contains("is-left") ? "left" : "right",
            };
            if (move.to === move.from && move.index === drag.index) return;
            this.dispatchEvent(new CustomEvent<MindmapMove>("sui-mindmap-move", { detail: move, bubbles: true, composed: true }));
            const raw = this.getAttribute("data-move-trigger");
            if (!raw || !bus) return;
            let template: Trigger;
            try { template = JSON.parse(raw) as Trigger; }
            catch (err) { console.error("sui-mindmap: bad data-move-trigger JSON", err, raw); return; }
            void bus.dispatch(moveTrigger(template, move), dragged.querySelector<HTMLElement>(`:scope > ${NODE}`) ?? dragged);
        }

        /**
         * Where a node stands among its parent's children. Under the node in
         * the middle of a balanced map the right side counts first, then the
         * left — the order the server gave them in.
         */
        private indexOf(item: HTMLElement): number {
            const list = item.parentElement as HTMLElement;
            const at = Array.prototype.indexOf.call(list.children, item) as number;
            if (!list.classList.contains("is-left")) return at;
            const right = list.parentElement?.querySelector(`:scope > ${BRANCH}:not(.is-left)`);
            return (right ? right.children.length : 0) + at;
        }

        /**
         * The list a node's children stand in — the left one of a middle node
         * when asked — made, with the toggle, where there was none.
         */
        private branchOf(item: HTMLElement, left: boolean): HTMLElement {
            const existing = item.querySelector<HTMLElement>(`:scope > ${BRANCH}${left ? ".is-left" : ":not(.is-left)"}`);
            if (existing) return existing;
            const node = item.querySelector<HTMLElement>(`:scope > ${NODE}`)!;
            let toggle = item.querySelector<HTMLElement>(`:scope > ${TOGGLE}`);
            if (!toggle) {
                const made = document.createElement("button");
                made.className = "sui-mindmap-toggle";
                made.type = "button";
                made.setAttribute("aria-label", "Collapse");
                node.after(made);
                toggle = made;
            }
            const list = document.createElement("ul");
            list.className = left ? "sui-mindmap-branch is-left" : "sui-mindmap-branch";
            list.setAttribute("role", "group");
            // The same places the renderer puts them: left of the node, or after the toggle.
            if (left) node.before(list); else toggle.after(list);
            item.setAttribute("aria-expanded", "true");
            return list;
        }

        /** After a move: counts on the toggles are right, and a node left without children has no toggle. */
        tidy(left: HTMLElement): void {
            if (left.matches(BRANCH) && !left.classList.contains("sui-mindmap-roots") && left.children.length === 0) {
                const item = left.parentElement as HTMLElement;
                left.remove();
                // The other side of a middle node may still hold something.
                if (!item.querySelector(`:scope > ${BRANCH}`)) {
                    item.querySelector(`:scope > ${TOGGLE}`)?.remove();
                    item.classList.remove("is-collapsed");
                    item.removeAttribute("aria-expanded");
                }
            }
            this.querySelectorAll<HTMLElement>(ITEM).forEach(item => {
                const toggle = item.querySelector(`:scope > ${TOGGLE}`);
                if (!toggle) return;
                let count = 0;
                item.querySelectorAll(`:scope > ${BRANCH}`).forEach(list => { count += list.children.length; });
                toggle.textContent = String(count);
            });
        }

        private onDragEnd(): void {
            const dragged = this.drag ? this.item(this.drag.node) : null;
            this.drag = null;
            if (dragged) this.settle(dragged);
            else this.mark(null);
        }

        private settle(item: HTMLElement): void {
            item.classList.remove("is-dragging");
            this.mark(null);
        }
    }

    customElements.define("sui-mindmap", SuiMindmapElement);
}
