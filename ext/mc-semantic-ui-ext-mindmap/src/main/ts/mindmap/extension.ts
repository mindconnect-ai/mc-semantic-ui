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
    return `<sui-mindmap class="${cls(balanced ? "sui-mindmap is-balanced" : "sui-mindmap", node)}"${evt(node)} id="${esc(node.id)}" data-sui="mindmap"${readOnly}${move}${toggle}>`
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
        + `<div class="${cls("sui-mindmap-node", node)}"${evt(node)}${draggable}${accent(node.color)}>`
        + `<div class="sui-mindmap-node-head"><span class="sui-mindmap-node-title">${esc(node.title)}</span>${badge}</div>${desc}${tags}</div>`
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
const MARKS = ["is-drop-before", "is-drop-into", "is-drop-after"];

/** The drag in progress: the branch by id (a re-render may swap the element) and where it started. */
interface DragState {
    node: string;
    from: string;
    index: number;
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
            if (this.wired) return;
            this.wired = true;
            this.addEventListener("click", e => this.onClick(e));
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
            const toggle = e.target instanceof Element ? e.target.closest<HTMLElement>(TOGGLE) : null;
            if (!toggle || !this.contains(toggle)) return;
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
        private tidy(left: HTMLElement): void {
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
