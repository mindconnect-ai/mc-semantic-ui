/**
 * The stub DOM of mini-dom.mjs with markup that is really parsed: setting
 * innerHTML or outerHTML builds elements, and outerHTML puts them in the
 * element's place — so a redraw shows as new element objects, the way it does
 * in a browser with the fallback morpher. Enough HTML for what the renderers
 * write (quoted attributes, void elements, comments); text is kept per element
 * for textContent, not in order. No jsdom, like the other TypeScript tests.
 */
import { El, installControls } from "./mini-dom.mjs";

const VOID = new Set(["input", "br", "img", "hr", "meta", "link", "col", "source", "wbr", "area", "base", "embed"]);

export class HtmlEl extends El {
    constructor(tag, attrs = {}) {
        super(tag, attrs);
        this.text = "";
    }
    get nodeType() { return 1; }
    get firstElementChild() { return this.children[0] ?? null; }
    get firstChild() { return this.children[0] ?? null; }
    get textContent() { return this.text + this.children.map(c => c.textContent).join(""); }
    get offsetHeight() { return 0; }
    appendChild(c) {
        c.remove();
        return super.appendChild(c);
    }
    get innerHTML() { return ""; }
    set innerHTML(html) {
        for (const c of this.children) c.parentElement = null;
        this.children = [];
        this.text = "";
        for (const c of parse(html)) this.appendChild(c);
    }
    get outerHTML() { return ""; }
    set outerHTML(html) {
        const parent = this.parentElement;
        if (!parent) return;
        const fresh = parse(html);
        const at = parent.children.indexOf(this);
        for (const c of fresh) c.parentElement = parent;
        parent.children.splice(at, 1, ...fresh);
        this.parentElement = null;
    }
    focus() { globalThis.document.activeElement = this; }
}

/** Elements for the renderer's markup; inputs and textareas are the control classes. */
function make(tag, attrs) {
    if (tag === "input") return new globalThis.HTMLInputElement(tag, attrs);
    if (tag === "textarea") return new globalThis.HTMLTextAreaElement(tag, attrs);
    return new HtmlEl(tag, attrs);
}

const decode = (s) => s.replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&#x27;/g, "'")
    .replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&amp;/g, "&");

export function parse(html) {
    const root = new HtmlEl("#fragment");
    const stack = [root];
    let i = 0;
    const top = () => stack[stack.length - 1];
    while (i < html.length) {
        if (html.startsWith("<!--", i)) {
            const end = html.indexOf("-->", i);
            i = end < 0 ? html.length : end + 3;
        } else if (html.startsWith("</", i)) {
            const end = html.indexOf(">", i);
            const tag = html.slice(i + 2, end).trim().toUpperCase();
            for (let k = stack.length - 1; k > 0; k--) {
                if (stack[k].tagName === tag) { stack.length = k; break; }
            }
            i = end + 1;
        } else if (html[i] === "<" && /[a-zA-Z]/.test(html[i + 1] ?? "")) {
            let j = i + 1;
            while (/[\w-]/.test(html[j])) j++;
            const tag = html.slice(i + 1, j).toLowerCase();
            const attrs = {};
            let selfClosing = false;
            for (;;) {
                while (/\s/.test(html[j])) j++;
                if (html[j] === ">") { j++; break; }
                if (html.startsWith("/>", j)) { j += 2; selfClosing = true; break; }
                let k = j;
                while (k < html.length && !/[\s=>]/.test(html[k]) && !html.startsWith("/>", k)) k++;
                const name = html.slice(j, k);
                j = k;
                let value = "";
                if (html[j] === "=") {
                    j++;
                    const quote = html[j];
                    if (quote === '"' || quote === "'") {
                        const end = html.indexOf(quote, j + 1);
                        value = html.slice(j + 1, end);
                        j = end + 1;
                    } else {
                        let e = j;
                        while (e < html.length && !/[\s>]/.test(html[e])) e++;
                        value = html.slice(j, e);
                        j = e;
                    }
                }
                attrs[name] = decode(value);
            }
            const el = make(tag, attrs);
            top().appendChild(el);
            if (!VOID.has(tag) && !selfClosing) stack.push(el);
            i = j;
        } else {
            const end = html.indexOf("<", i + 1);
            const stop = end < 0 ? html.length : end;
            top().text += decode(html.slice(i, stop));
            i = stop;
        }
    }
    const out = [...root.children];
    for (const c of out) c.parentElement = null;
    return out;
}

/**
 * Installs the DOM: mini-dom's globals, with inputs and textareas on top of
 * HtmlEl, and a document whose body holds {@code html}. Returns the body.
 */
export function installHtmlDom(html = "") {
    installControls();
    // The control classes, re-based on HtmlEl so they parse and replace like the rest.
    globalThis.HTMLInputElement = class extends HtmlEl {
        get name() { return this.attrs.name; }
        get type() { return this.attrs.type ?? "text"; }
        get value() { return this.attrs.value ?? ""; }
        set value(v) { this.attrs.value = String(v); }
        get checked() { return "checked" in this.attrs; }
        set checked(v) { if (v) this.attrs.checked = ""; else delete this.attrs.checked; }
    };
    globalThis.HTMLTextAreaElement = class extends HtmlEl {
        get name() { return this.attrs.name; }
        get value() { return this.attrs.value ?? ""; }
        set value(v) { this.attrs.value = String(v); }
    };
    globalThis.HTMLElement = HtmlEl;
    globalThis.Element = HtmlEl;
    const body = new HtmlEl("body", { id: "sui-root" });
    body.innerHTML = html;
    const find = (el, id) => {
        for (const c of el.children) {
            if (c.id === id) return c;
            const hit = find(c, id);
            if (hit) return hit;
        }
        return null;
    };
    globalThis.window = { getComputedStyle: () => ({ position: "static" }), innerWidth: 1000, innerHeight: 800, setTimeout };
    globalThis.document = {
        body,
        activeElement: body,
        getElementById: (id) => find(body, id),
        createElement: (t) => new HtmlEl(t),
        querySelectorAll: (s) => body.querySelectorAll(s),
        querySelector: (s) => body.querySelector(s),
        addEventListener() { }, removeEventListener() { }, dispatchEvent() { return true; },
    };
    globalThis.requestAnimationFrame = (fn) => { fn(); return 0; };
    globalThis.getComputedStyle = () => ({ overflowY: "visible", overflowX: "visible", position: "static" });
    return body;
}
