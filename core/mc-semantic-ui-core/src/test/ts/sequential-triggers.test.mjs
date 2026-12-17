/**
 * A page marked sequentialTriggers: its triggers go out one after the other,
 * so answers that build on each other — patches against the page the previous
 * answer left — are applied in the order the server gave them, even when the
 * network would hand them back the other way round.
 *
 * The real SuiEventBus over the stub DOM (support/mini-dom.mjs) and a fetcher
 * whose answers the test releases by hand.
 */
import { test, describe } from "node:test";
import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import path from "node:path";
import { El, installControls } from "./support/mini-dom.mjs";

const DIST = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../../target/ts-dist");

installControls();
const { SuiEventBus } = await import(`${DIST}/eventbus.js`);

const trigger = (url) => ({ url, method: "POST", behavior: "APPLY_RESPONSE" });

/** A bus on an empty screen; `seeded` plays a hybrid document whose #sui-root is marked. */
function screen({ seeded = false } = {}) {
    const root = new El("div", { id: "root" });
    const suiRoot = new El("div", seeded ? { id: "sui-root", "data-sui-sequential-triggers": "" } : { id: "sui-root" });
    const page = new El("body", {}, [root]);
    globalThis.location = new URL("http://localhost/counter");
    globalThis.window = {
        location: globalThis.location,
        addEventListener() { }, innerWidth: 1000, innerHeight: 800,
        history: { pushState() { }, replaceState() { } },
        getComputedStyle: () => ({ position: "static" }),
    };
    globalThis.document = {
        body: page, cookie: "",
        getElementById: (id) => id === "sui-root" ? suiRoot : id === "root" ? root : null,
        createElement: (t) => new El(t),
        querySelectorAll: (s) => page.querySelectorAll(s),
        querySelector: (s) => page.querySelector(s),
        addEventListener() { }, removeEventListener() { }, dispatchEvent() { return true; },
    };
    globalThis.requestAnimationFrame = (fn) => { fn(); return 0; };
    globalThis.getComputedStyle = () => ({ overflowY: "visible", overflowX: "visible", position: "static" });

    const applied = [];
    const renderer = {
        render: () => "", seedModels() { }, mount() { },
        applyPatch: (patch) => applied.push(patch.patches[0]?.targetId),
        showLoading() { }, hideLoading() { }, setInputReader() { }, tree: () => null,
    };
    const bus = new SuiEventBus(renderer, root);

    const requests = [];
    bus.setFetcher((url, init) => new Promise((resolve) => {
        requests.push({
            url,
            answer: (target) => resolve(new Response(JSON.stringify({
                type: "patch", patches: [{ op: "MERGE", targetId: target, attributes: {} }],
            }), { status: 200, headers: { "Content-Type": "application/json" } })),
        });
    }));
    bus.setHistoryEnabled(false);
    return { bus, requests, applied };
}

const settle = () => new Promise(r => setTimeout(r, 5));
const sequentialPage = { type: "page", node: { type: "text", id: "t" }, sequentialTriggers: true };

describe("sequential triggers", () => {
    test("on a sequential page the second trigger waits, so its answer is applied second", async () => {
        const { bus, requests, applied } = screen();
        bus.applyPage(sequentialPage);

        const refresh = bus.dispatch(trigger("/sui/s/page/refresh"));
        const click = bus.dispatch(trigger("/sui/s/save/click"));
        await settle();
        assert.equal(requests.length, 1, "the click waits for the refresh's answer");

        requests[0].answer("after-refresh");
        await refresh;
        await settle();
        assert.equal(requests.length, 2);
        requests[1].answer("after-click");
        await click;
        assert.deepEqual(applied, ["after-refresh", "after-click"]);
    });

    test("side by side, answers are applied as they arrive — the case the flag is for", async () => {
        const { bus, requests, applied } = screen();
        bus.applyPage({ type: "page", node: { type: "text", id: "t" } });

        const refresh = bus.dispatch(trigger("/sui/s/page/refresh"));
        const click = bus.dispatch(trigger("/sui/s/save/click"));
        await settle();
        assert.equal(requests.length, 2);
        requests[1].answer("after-click");
        requests[0].answer("after-refresh");
        await Promise.all([refresh, click]);
        assert.deepEqual(applied, ["after-click", "after-refresh"]);
    });

    test("a page without the flag clears it", async () => {
        const { bus, requests } = screen();
        bus.applyPage(sequentialPage);
        bus.applyPage({ type: "page", node: { type: "text", id: "t" } });

        bus.dispatch(trigger("/a"));
        bus.dispatch(trigger("/b"));
        await settle();
        assert.equal(requests.length, 2);
    });

    test("a hybrid document marks it on #sui-root", async () => {
        const { bus, requests } = screen({ seeded: true });

        bus.dispatch(trigger("/a"));
        bus.dispatch(trigger("/b"));
        await settle();
        assert.equal(requests.length, 1);
    });
});
