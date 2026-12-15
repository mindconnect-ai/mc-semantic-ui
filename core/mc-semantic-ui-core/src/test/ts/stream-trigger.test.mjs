/**
 * A "trigger" stream event: the server tells the page to fire a trigger, and
 * the bus fires it through dispatch — so it goes out with the page's request
 * headers, waits its turn in the trigger queue, and its answer is applied like
 * a click's. No target element is needed for it, nor for the done after it. And a server-rendered page
 * opens the streams it names in #sui-active-streams.
 *
 * The real SuiEventBus over the stub DOM (support/mini-dom.mjs), a fetcher
 * that answers a GET with a stream the test writes into and a POST with a
 * patch the test releases.
 */
import { test, describe } from "node:test";
import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import path from "node:path";
import { El, installControls } from "./support/mini-dom.mjs";

const DIST = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../../target/ts-dist");

installControls();
const { SuiEventBus } = await import(`${DIST}/eventbus.js`);

function screen({ seededStreams = null } = {}) {
    const root = new El("div", { id: "root" });
    const page = new El("body", {}, [root]);
    globalThis.location = new URL("http://localhost/products");
    globalThis.window = {
        location: globalThis.location,
        addEventListener() { }, innerWidth: 1000, innerHeight: 800,
        history: { pushState() { }, replaceState() { } },
        getComputedStyle: () => ({ position: "static" }),
    };
    globalThis.document = {
        body: page, cookie: "",
        getElementById: (id) => id === "sui-active-streams" && seededStreams
            ? { textContent: JSON.stringify(seededStreams) }
            : id === "root" ? root : null,
        createElement: (t) => new El(t),
        querySelectorAll: (s) => page.querySelectorAll(s),
        querySelector: (s) => page.querySelector(s),
        addEventListener() { }, removeEventListener() { }, dispatchEvent() { return true; },
    };
    globalThis.requestAnimationFrame = (fn) => { fn(); return 0; };
    globalThis.getComputedStyle = () => ({ overflowY: "visible", overflowX: "visible", position: "static" });

    const applied = [];
    const renderer = {
        render: () => "", seedModels() { }, applyPatch(p) { applied.push(p); }, mount() { },
        showLoading() { }, hideLoading() { }, setInputReader() { }, tree: () => null,
    };
    const bus = new SuiEventBus(renderer, root);

    const streams = [];
    const posts = [];
    bus.setFetcher((url, init) => {
        if ((init?.method ?? "GET") === "GET") {
            let controller;
            const body = new ReadableStream({ start(c) { controller = c; } });
            init?.signal?.addEventListener("abort", () => { try { controller.error(new DOMException("aborted", "AbortError")); } catch { } });
            streams.push({ url, write: (text) => controller.enqueue(new TextEncoder().encode(text)) });
            return Promise.resolve(new Response(body, { status: 200, headers: { "Content-Type": "text/event-stream" } }));
        }
        return new Promise((resolve) => posts.push({
            url, method: init.method, headers: new Headers(init?.headers),
            answer: (body) => resolve(new Response(JSON.stringify(body), {
                status: 200, headers: { "Content-Type": "application/json" },
            })),
        }));
    });
    bus.setHistoryEnabled(false);
    bus.setLoadingPolicy("manual");
    return { bus, streams, posts, applied };
}

const settle = () => new Promise(r => setTimeout(r, 10));

const refresh = { url: "/sui/s/abc/sui-page/refresh", method: "POST", behavior: "APPLY_RESPONSE" };
const frame = (trigger) => `event: trigger\ndata: ${JSON.stringify(trigger)}\n\n`;

describe("trigger stream event", () => {
    test("is fired like a click: the page's request headers go along and the answer is applied", async () => {
        const { bus, streams, posts, applied } = screen();
        // No element on the page carries the channel id: a trigger needs none.
        bus.applyPage({
            type: "page", node: { type: "text", id: "t" },
            requestHeaders: { "Sui-View-State": "packet-1" },
            activeStreams: [{ channelId: "sui-push-abc", resumeUrl: "/sui/s/abc/push" }],
        });
        await settle();
        assert.equal(streams.length, 1);
        assert.equal(streams[0].url, "/sui/s/abc/push?lastSeq=0");

        streams[0].write(frame(refresh));
        await settle();
        assert.equal(posts.length, 1);
        assert.equal(posts[0].url, "/sui/s/abc/sui-page/refresh");
        assert.equal(posts[0].method, "POST");
        assert.equal(posts[0].headers.get("Sui-View-State"), "packet-1");
        posts[0].answer({ patches: [{ op: "MERGE", targetId: "t", attributes: { text: "new" } }] });
        await settle();
        assert.equal(applied.length, 1);
        assert.equal(applied[0].patches[0].targetId, "t");
    });

    test("a second trigger after the stream's done is fired too: done needs no target element either", async () => {
        const { bus, streams, posts } = screen();
        bus.applyPage({
            type: "page", node: { type: "text", id: "t" },
            activeStreams: [{ channelId: "sui-push-abc", resumeUrl: "/sui/s/abc/push" }],
        });
        await settle();
        // What the server's push broker writes per signal: the trigger, then done.
        streams[0].write(frame(refresh) + "event: done\ndata: \n\n");
        await settle();
        assert.equal(posts.length, 1);
        posts[0].answer({ patches: [] });
        await settle();

        streams[0].write(frame(refresh) + "event: done\ndata: \n\n");
        await settle();
        assert.equal(posts.length, 2, "the second signal is fired, not queued behind the first done");
    });

    test("waits behind a trigger the user fired, when the page carries request headers", async () => {
        const { bus, streams, posts } = screen();
        bus.applyPage({
            type: "page", node: { type: "text", id: "t" },
            requestHeaders: { "Sui-View-State": "packet-1" },
            activeStreams: [{ channelId: "sui-push-abc", resumeUrl: "/sui/s/abc/push" }],
        });
        await settle();
        const click = bus.dispatch({ url: "/sui/s/abc/save/click", method: "POST", behavior: "APPLY_RESPONSE" });
        await settle();
        streams[0].write(frame(refresh));
        await settle();
        assert.equal(posts.length, 1, "the refresh waits for the click's answer");
        posts[0].answer({ patches: [] });
        await click;
        await settle();
        assert.equal(posts.length, 2);
        assert.equal(posts[1].url, "/sui/s/abc/sui-page/refresh");
    });

    test("a server-rendered page opens the streams its document names", async () => {
        const { streams } = screen({ seededStreams: [{ channelId: "sui-push-abc", resumeUrl: "/sui/s/abc/push" }] });
        await settle();
        assert.equal(streams.length, 1);
        assert.equal(streams[0].url, "/sui/s/abc/push?lastSeq=0");
    });
});
