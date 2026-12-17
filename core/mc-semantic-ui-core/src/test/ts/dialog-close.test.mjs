/**
 * Closing a dialog: with an onClose trigger the ×, the backdrop and Escape
 * fire it and leave the overlay to the answer; without one the overlay goes
 * on the client, as before. The real bus, a stub DOM (support/mini-dom.mjs),
 * a recording fetcher; the renderer half (markup) is checked here too.
 */
import { test, describe, before } from "node:test";
import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import path from "node:path";
import { El, installControls } from "./support/mini-dom.mjs";

const DIST = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../../target/ts-dist");

describe("dialog close", () => {
    let requests, removed, withTrigger, plain, renderDialog;

    const dialogHost = (id, attrs) => {
        const close = new El("button", { class: "sui-dialog-close", "data-sui-dialog-close": "" });
        const backdrop = new El("div", { class: "sui-dialog-backdrop", "data-sui-dialog-close": "" });
        const input = new El("input", { name: "x" });
        const box = new El("div", { class: "sui-dialog" }, [new El("div", { class: "sui-dialog-header" }, [close]), input]);
        const host = new El("div", { class: "sui-dialog-host", id, ...attrs }, [backdrop, box]);
        return { host, close, backdrop, input };
    };

    const event = (type, target, extra = {}) => ({ type, target, bubbles: true, defaultPrevented: false,
        preventDefault() { this.defaultPrevented = true; }, stopPropagation() { }, ...extra });

    before(async () => {
        installControls();
        requests = [];
        removed = [];
        withTrigger = dialogHost("edit", { "data-close-trigger": JSON.stringify({ url: "/sui/s/1/edit/close", method: "POST", behavior: "APPLY_RESPONSE" }) });
        plain = dialogHost("info", {});
        const dialogs = new El("div", { id: "sui-dialogs", class: "sui-dialogs" }, [withTrigger.host, plain.host]);
        const root = new El("div", { id: "root" });
        const body = new El("body", {}, [root, dialogs]);
        const byId = (id, from = body) => from.id === id ? from : from.children.map(c => byId(id, c)).find(Boolean) ?? null;
        globalThis.window = { location: { pathname: "/", search: "", href: "http://localhost/" }, addEventListener() { }, innerWidth: 1000, innerHeight: 800,
            history: { pushState() { }, replaceState() { } } };
        globalThis.document = { body, getElementById: (id) => byId(id), createElement: (t) => new El(t),
            querySelectorAll: (s) => body.querySelectorAll(s), querySelector: (s) => body.querySelector(s),
            addEventListener() { }, removeEventListener() { } };
        globalThis.requestAnimationFrame = (fn) => { fn(); return 0; };
        globalThis.getComputedStyle = () => ({ overflowY: "visible", overflowX: "visible" });
        const { SuiEventBus } = await import(`${DIST}/eventbus.js`);
        ({ renderDialog } = await import(`${DIST}/renderers/dialog.js`));
        const renderer = { render: () => "", seedModels() { }, applyPatch() { }, showLoading() { }, hideLoading() { }, mount() { },
            removeAnimated: (el) => removed.push(el.id) };
        const bus = new SuiEventBus(renderer, root);
        bus.setFetcher(async (url, init) => {
            requests.push(`${init.method} ${url}`);
            return { ok: true, status: 200, headers: { get: () => "application/json" }, json: async () => ({ patches: [] }), text: async () => "{}" };
        });
        const fire = async (e) => { e.target.dispatchEvent(e); await new Promise(r => setTimeout(r, 10)); };
        await fire(event("click", withTrigger.close));
        await fire(event("click", withTrigger.backdrop));
        await fire(event("keydown", withTrigger.input, { key: "Escape" }));
        await fire(event("click", plain.close));
        await fire(event("keydown", plain.input, { key: "Escape" }));
    });

    test("the ×, the backdrop and Escape fire onClose and leave the overlay to the answer", () => {
        assert.deepEqual(requests, ["POST /sui/s/1/edit/close", "POST /sui/s/1/edit/close", "POST /sui/s/1/edit/close"]);
        assert.ok(!removed.includes("edit"));
    });

    test("a dialog without onClose is removed on the client, by × and by Escape", () => {
        assert.deepEqual(removed, ["info", "info"]);
    });

    test("with onClose the × is a button in a form posting to the trigger, and the host carries the trigger", () => {
        const html = renderDialog({ type: "dialog", id: "edit", title: "Edit",
            onClose: { url: "/sui/s/1/edit/close", method: "POST", behavior: "APPLY_RESPONSE" } }, { render: () => "" });
        assert.match(html, /<form class="sui-dialog-close-form" method="post" action="\/sui\/s\/1\/edit\/close"><button type="submit" class="sui-dialog-close" data-sui-dialog-close aria-label="Close">×<\/button><\/form>/);
        assert.match(html, /data-close-trigger='\{"url":"\/sui\/s\/1\/edit\/close"/);
    });
});
