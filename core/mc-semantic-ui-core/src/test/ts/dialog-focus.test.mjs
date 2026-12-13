/**
 * A dialog that opens takes the focus — its first field, else the box —, so
 * Escape and typing reach it at once; a dialog that was open already keeps
 * the focus where it is when a patch touches it. Escape with the focus
 * outside every dialog closes the topmost one, unless an open menu takes it.
 * The real bus over the stub DOM (support/mini-dom.mjs), with a
 * MutationObserver stand-in and focus() that records document.activeElement.
 */
import { test, describe, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import path from "node:path";
import { El, installControls } from "./support/mini-dom.mjs";

const DIST = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../../target/ts-dist");

const observers = new Set();
class FakeMutationObserver {
    constructor(callback) { this.callback = callback; this.targets = new Set(); }
    observe(target) { this.targets.add(target); observers.add(this); }
    disconnect() { this.targets.clear(); observers.delete(this); }
    takeRecords() { return []; }
}
function mutated(node) {
    for (const o of [...observers]) {
        if ([...o.targets].some(t => t.contains(node))) o.callback([{ type: "childList", target: node }], o);
    }
}

/** An element whose focus() is the browser's: it becomes document.activeElement. */
class Focusable extends El {
    focus() { globalThis.document.activeElement = this; }
}

const settle = () => new Promise(r => setTimeout(r, 10));
const keydown = (target, key = "Escape") => ({ type: "keydown", key, target, bubbles: true, defaultPrevented: false,
    preventDefault() { this.defaultPrevented = true; }, stopPropagation() { } });

describe("dialog focus and Escape", () => {
    let bus, dialogs, button, requests, root, body;

    /** A dialog host as the renderer draws it; `withField` puts an input into its body. */
    const dialog = (id, withField) => {
        const field = withField ? new Focusable("input", { name: "name", type: "text" }) : null;
        const hidden = new Focusable("input", { name: "id", type: "hidden" });
        const box = new Focusable("div", { class: "sui-dialog", role: "dialog" }, [
            new El("div", { class: "sui-dialog-header" }, [new El("button", { class: "sui-dialog-close", "data-sui-dialog-close": "" })]),
            new El("div", { class: "sui-dialog-body" }, field ? [hidden, field] : [hidden])]);
        const host = new El("div", { class: "sui-dialog-host", id,
            "data-close-trigger": JSON.stringify({ url: `/sui/s/1/${id}/close`, method: "POST", behavior: "APPLY_RESPONSE" }) }, [box]);
        return { host, field, box };
    };
    const open = async (d) => { dialogs.appendChild(d.host); mutated(d.host); await settle(); };

    beforeEach(async () => {
        observers.clear();
        installControls();
        button = new Focusable("button", { id: "new" });
        root = new El("div", { id: "root" }, [button]);
        dialogs = new El("div", { id: "sui-dialogs", class: "sui-dialogs" });
        body = new El("body", {}, [root, dialogs]);
        const byId = (id, from = body) => from.id === id ? from : from.children.map(c => byId(id, c)).find(Boolean) ?? null;
        globalThis.window = { location: { pathname: "/", search: "", href: "http://localhost/" }, addEventListener() { }, innerWidth: 1000, innerHeight: 800,
            history: { pushState() { }, replaceState() { } } };
        globalThis.document = { body, activeElement: body, getElementById: (id) => byId(id), createElement: (t) => new El(t),
            querySelectorAll: (s) => body.querySelectorAll(s), querySelector: (s) => body.querySelector(s),
            addEventListener() { }, removeEventListener() { } };
        globalThis.requestAnimationFrame = (fn) => { fn(); return 0; };
        globalThis.getComputedStyle = () => ({ overflowY: "visible", overflowX: "visible" });
        globalThis.MutationObserver = FakeMutationObserver;
        const { SuiEventBus } = await import(`${DIST}/eventbus.js`);
        const renderer = { render: () => "", seedModels() { }, applyPatch() { }, showLoading() { }, hideLoading() { }, mount() { },
            removeAnimated() { } };
        bus = new SuiEventBus(renderer, root);
        requests = [];
        bus.setFetcher(async (url, init) => {
            requests.push(`${init.method} ${url}`);
            return { ok: true, status: 200, headers: { get: () => "application/json" }, json: async () => ({ patches: [] }), text: async () => "{}" };
        });
        await settle();
        button.focus();
    });

    test("an opened dialog takes the focus: its first field", async () => {
        const d = dialog("edit", true);
        await open(d);
        assert.equal(document.activeElement, d.field);
    });

    test("without a field the dialog box takes it", async () => {
        const d = dialog("notice", false);
        await open(d);
        assert.equal(document.activeElement, d.box);
        assert.equal(d.box.getAttribute("tabindex"), "-1");
    });

    test("a patch to a dialog that was open does not move the focus", async () => {
        const d = dialog("edit", true);
        await open(d);
        button.focus();
        // A MERGE redraws the dialog: a new element under the same id.
        d.host.remove();
        const again = dialog("edit", true);
        await open(again);
        assert.equal(document.activeElement, button);
    });

    test("Escape with the focus outside every dialog closes the topmost one", async () => {
        await open(dialog("first", true));
        await open(dialog("second", true));
        button.focus();
        button.dispatchEvent(keydown(button));
        await settle();
        assert.deepEqual(requests, ["POST /sui/s/1/second/close"]);
    });

    test("an open menu takes Escape first", async () => {
        await open(dialog("edit", true));
        root.appendChild(new El("details", { class: "sui-menu-button", open: "" }));
        button.focus();
        button.dispatchEvent(keydown(button));
        await settle();
        assert.deepEqual(requests, []);
    });
});
