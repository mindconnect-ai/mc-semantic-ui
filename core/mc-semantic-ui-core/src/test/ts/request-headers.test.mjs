/**
 * A page's requestHeaders: sent with every trigger the page fires, replaced by
 * an answer that names them, dropped by the next page — and, while there are
 * any, triggers go out one after the other, so the second click sends what
 * the first click's answer left.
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

/** A bus on an empty screen; `seeded` plays the server-rendered document's header block. */
function screen({ seeded = null } = {}) {
    const root = new El("div", { id: "root" });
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
        getElementById: (id) => id === "sui-request-headers" && seeded
            ? { textContent: JSON.stringify(seeded) }
            : id === "root" ? root : null,
        createElement: (t) => new El(t),
        querySelectorAll: (s) => page.querySelectorAll(s),
        querySelector: (s) => page.querySelector(s),
        addEventListener() { }, removeEventListener() { }, dispatchEvent() { return true; },
    };
    globalThis.requestAnimationFrame = (fn) => { fn(); return 0; };
    globalThis.getComputedStyle = () => ({ overflowY: "visible", overflowX: "visible", position: "static" });

    const renderer = {
        render: () => "", seedModels() { }, applyPatch() { }, mount() { },
        showLoading() { }, hideLoading() { }, setInputReader() { }, tree: () => null,
    };
    const bus = new SuiEventBus(renderer, root);

    /** Every request, with a way to answer it: `answer(body, headers, status)`. */
    const requests = [];
    bus.setFetcher((url, init) => new Promise((resolve) => {
        requests.push({
            url, headers: new Headers(init?.headers),
            answer: (body = { patches: [] }, headers = {}, status = 200) => resolve(new Response(JSON.stringify(body), {
                status, headers: { "Content-Type": "application/json", ...headers },
            })),
        });
    }));
    bus.setHistoryEnabled(false);
    return { bus, requests };
}

const settle = () => new Promise(r => setTimeout(r, 5));

describe("request headers", () => {
    test("a page's headers go out with its triggers, and an answer replaces them", async () => {
        const { bus, requests } = screen();
        bus.applyPage({ type: "page", node: { type: "text", id: "t" }, requestHeaders: { "X-State": "one" } });

        const first = bus.dispatch(trigger("/sui/s/inc/click"));
        await settle();
        assert.equal(requests[0].headers.get("X-State"), "one");
        requests[0].answer({ patches: [] }, { "X-State": "two" });
        await first;

        const second = bus.dispatch(trigger("/sui/s/inc/click"));
        await settle();
        assert.equal(requests[1].headers.get("X-State"), "two");
        // An answer that does not name it leaves the value alone.
        requests[1].answer();
        await second;
        bus.dispatch(trigger("/sui/s/inc/click"));
        await settle();
        assert.equal(requests[2].headers.get("X-State"), "two");
    });

    test("a second trigger waits for the first one's answer and sends what it left", async () => {
        const { bus, requests } = screen();
        bus.applyPage({ type: "page", node: { type: "text", id: "t" }, requestHeaders: { "X-State": "one" } });

        const first = bus.dispatch(trigger("/a"));
        const second = bus.dispatch(trigger("/b"));
        await settle();
        assert.equal(requests.length, 1, "the second waits");

        requests[0].answer({ patches: [] }, { "X-State": "two" });
        await first;
        await settle();
        assert.equal(requests.length, 2);
        assert.equal(requests[1].url, "/b");
        assert.equal(requests[1].headers.get("X-State"), "two");
        requests[1].answer();
        await second;
    });

    test("without request headers triggers are not held back", async () => {
        const { bus, requests } = screen();
        bus.applyPage({ type: "page", node: { type: "text", id: "t" } });

        bus.dispatch(trigger("/a"));
        bus.dispatch(trigger("/b"));
        await settle();
        assert.equal(requests.length, 2);
        assert.equal(requests[0].headers.get("X-State"), null);
    });

    test("a page answer brings its own set, and one without any clears it", async () => {
        const { bus, requests } = screen();
        bus.applyPage({ type: "page", node: { type: "text", id: "t" }, requestHeaders: { "X-State": "one" } });

        const first = bus.dispatch(trigger("/a"));
        await settle();
        requests[0].answer({ type: "page", node: { type: "text", id: "t" }, requestHeaders: { "X-State": "fresh" } });
        await first;
        const second = bus.dispatch(trigger("/b"));
        await settle();
        assert.equal(requests[1].headers.get("X-State"), "fresh");

        requests[1].answer({ type: "page", node: { type: "text", id: "other" } });
        await second;
        bus.dispatch(trigger("/c"));
        await settle();
        assert.equal(requests[2].headers.get("X-State"), null);
    });

    test("a server-rendered page hands its headers over in the document", async () => {
        const { bus, requests } = screen({ seeded: { "X-State": "from-html" } });
        bus.dispatch(trigger("/a"));
        await settle();
        assert.equal(requests[0].headers.get("X-State"), "from-html");
    });

    test("another origin gets nothing", async () => {
        const { bus, requests } = screen({ seeded: { "X-State": "secret-ish" } });
        bus.dispatch(trigger("https://elsewhere.example/hook"));
        await settle();
        assert.equal(requests[0].headers.get("X-State"), null);
    });

    test("a failed answer keeps the value", async () => {
        const { bus, requests } = screen({ seeded: { "X-State": "one" } });
        const errors = [];
        bus.setOnError((e) => errors.push(e.kind));
        const first = bus.dispatch(trigger("/a"));
        await settle();
        requests[0].answer({ message: "boom" }, {}, 500);
        await first;
        bus.dispatch(trigger("/b"));
        await settle();
        assert.deepEqual(errors, ["http"]);
        assert.equal(requests[1].headers.get("X-State"), "one");
    });
});
