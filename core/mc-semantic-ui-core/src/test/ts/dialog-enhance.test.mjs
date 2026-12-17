/**
 * A RICHTEXT field in a dialog is wired like one in the root: what is typed
 * reaches the hidden input that the form posts. Dialogs live in the body-level
 * host #sui-dialogs, outside the bus root, so the bus has to watch and enhance
 * that host as well. The real bus, a stub DOM (support/mini-dom.mjs), and a
 * MutationObserver stand-in that reports a change only to an observer watching
 * an ancestor of it — as a browser does.
 */
import { test, describe, before } from "node:test";
import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import path from "node:path";
import { El, installControls } from "./support/mini-dom.mjs";

const DIST = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../../target/ts-dist");

/** Observers and what each watches; {@link #mutated} notifies those that see the node. */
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

/** The hidden input as a browser has it: the value property apart from the attribute. */
class HiddenInput extends El {
    constructor(attrs) { super("input", attrs); this.value = attrs.value ?? ""; }
}

describe("RICHTEXT field in a dialog", () => {
    let editor, input;

    before(async () => {
        installControls();
        const root = new El("div", { id: "root" });
        const body = new El("body", {}, [root]);
        const byId = (id, from = body) => from.id === id ? from : from.children.map(c => byId(id, c)).find(Boolean) ?? null;
        globalThis.window = { location: { pathname: "/", search: "", href: "http://localhost/" }, addEventListener() { }, innerWidth: 1000, innerHeight: 800,
            history: { pushState() { }, replaceState() { } }, getSelection: () => null };
        globalThis.document = { body, getElementById: (id) => byId(id), createElement: (t) => new El(t),
            querySelectorAll: (s) => body.querySelectorAll(s), querySelector: (s) => body.querySelector(s),
            addEventListener() { }, removeEventListener() { }, execCommand() { return false; }, queryCommandState() { return false; }, queryCommandValue() { return ""; } };
        globalThis.requestAnimationFrame = (fn) => { fn(); return 0; };
        globalThis.getComputedStyle = () => ({ overflowY: "visible", overflowX: "visible" });
        globalThis.MutationObserver = FakeMutationObserver;

        const { SuiEventBus } = await import(`${DIST}/eventbus.js`);
        // The stand-in renderer does what an APPEND into the dialog host does:
        // it adds the dialog, here a form with one RICHTEXT field.
        const renderer = { render: () => "", seedModels() { }, showLoading() { }, hideLoading() { }, mount() { },
            applyPatch(patch) {
                const host = document.getElementById(patch.targetId);
                editor = new El("div", { class: "sui-richtext-editor", id: "body__input", contenteditable: "true" });
                editor.innerHTML = "<p>Served</p>";
                input = new HiddenInput({ type: "hidden", name: "body", value: "<p>Served</p>", "data-sui-type": "RICHTEXT" });
                const field = new El("div", { class: "sui-richtext", "data-sui-richtext": "" }, [editor, input]);
                const dialog = new El("div", { class: "sui-dialog-host", id: "reply" }, [new El("form", {}, [field])]);
                host.appendChild(dialog);
                mutated(dialog);
            } };
        const bus = new SuiEventBus(renderer, root);
        await new Promise(r => setTimeout(r, 10));

        bus.applyPatch({ op: "APPEND", targetId: "sui-dialogs", node: { type: "dialog", id: "reply" } });
        await new Promise(r => setTimeout(r, 10));

        // Typing: the editor's content changes and it reports an input event.
        editor.innerHTML = "<p>Hallo Fust</p><p>Danke.</p>";
        editor.dispatchEvent(new Event("input", { bubbles: true }));
    });

    test("the hidden input carries what was typed", () => {
        assert.equal(input.value, "<p>Hallo Fust</p><p>Danke.</p>");
    });
});
