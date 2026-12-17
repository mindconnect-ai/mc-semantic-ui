/**
 * The UPLOAD behaviour: the files go out as multipart/form-data, and a
 * trigger that names a payload node sends that node's values beside them.
 *
 * The real SuiEventBus over the stub DOM (support/mini-dom.mjs) and a
 * recording fetcher; the body under test is the FormData that would have gone
 * out. Without a payload it holds the files and nothing else — what an upload
 * has always sent.
 */
import { test, describe } from "node:test";
import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import path from "node:path";
import { El, installControls } from "./support/mini-dom.mjs";

const DIST = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../../target/ts-dist");

installControls();
const { SuiEventBus } = await import(`${DIST}/eventbus.js`);

const Input = globalThis.HTMLInputElement;

/** An upload zone beside a form of options, freshly built. */
function screen() {
    const index = new Input("input", { name: "index", type: "checkbox", "data-sui-type": "BOOLEAN", checked: "" });
    const silent = new Input("input", { name: "silent", type: "checkbox", "data-sui-type": "BOOLEAN" });
    const note = new Input("input", { name: "note", type: "text", value: "Q3 report", "data-sui-type": "TEXT" });
    const empty = new Input("input", { name: "folder", type: "text", value: "", "data-sui-type": "TEXT" });
    const pages = new Input("input", { name: "pages", type: "text", value: "12", "data-sui-type": "NUMBER" });
    const tags = ["a", "b", "c"].map(v => new Input("input", {
        name: "tags", type: "checkbox", value: v, "data-sui-type": "MULTISELECT", ...(v === "b" ? {} : { checked: "" }),
    }));
    // The zone's own file input, inside the payload node: its value is a fake
    // path under the name the files travel under.
    const picker = new Input("input", { name: "files", type: "file", value: "C:\\fakepath\\a.txt" });
    const zone = new El("div", { id: "drop", "data-sui-upload": "", "data-sui-upload-name": "files" }, [picker]);
    const form = new El("form", { id: "options", "data-sui": "form" }, [index, silent, note, empty, pages, ...tags, zone]);
    const root = new El("div", { id: "root" }, [form]);
    const page = new El("body", {}, [root]);

    const all = new Map();
    const collect = (el) => { if (el.id) all.set(el.id, el); el.children.forEach(collect); };
    collect(page);

    globalThis.window = {
        location: { pathname: "/", search: "", href: "http://localhost/" },
        addEventListener() { }, innerWidth: 1000, innerHeight: 800,
        history: { pushState() { }, replaceState() { } },
        getComputedStyle: () => ({ position: "static" }),
    };
    globalThis.document = {
        body: page,
        getElementById: (id) => all.get(id) ?? null,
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
    const requests = [];
    bus.setFetcher(async (url, init) => {
        requests.push({ url, method: init?.method ?? "GET", body: init?.body ?? null, headers: init?.headers });
        return {
            ok: true, status: 200, headers: { get: () => "application/json" },
            json: async () => ({ patches: [] }), text: async () => "{}",
        };
    });
    return { bus, zone, requests };
}

const files = () => [new File(["one"], "a.txt", { type: "text/plain" }), new File(["two"], "b.txt")];

/** A FormData as [name, text] pairs, a file written as "file:<name>". */
const pairs = (body) => [...body.entries()].map(([k, v]) => [k, typeof v === "string" ? v : `file:${v.name}`]);

describe("the UPLOAD behaviour", () => {
    test("without a payload the request is the files alone", async () => {
        const s = screen();
        await s.bus.dispatch({ url: "/files", method: "POST", behavior: "UPLOAD" }, s.zone, files());

        assert.equal(s.requests.length, 1);
        assert.equal(s.requests[0].url, "/files");
        assert.equal(s.requests[0].method, "POST");
        assert.ok(s.requests[0].body instanceof FormData);
        assert.deepEqual(pairs(s.requests[0].body), [["files", "file:a.txt"], ["files", "file:b.txt"]]);
    });

    test("a payload node's values go along as form fields", async () => {
        const s = screen();
        await s.bus.dispatch({ url: "/files", method: "POST", behavior: "UPLOAD", payload: "options" }, s.zone, files());

        assert.equal(s.requests.length, 1);
        assert.ok(s.requests[0].body instanceof FormData);
        assert.deepEqual(pairs(s.requests[0].body), [
            ["files", "file:a.txt"], ["files", "file:b.txt"],
            // A checkbox is true or false, as in a GET's query string.
            ["index", "true"], ["silent", "false"],
            ["note", "Q3 report"],
            // An empty field sends nothing; a number is its digits.
            ["pages", "12"],
            // A list is one field per entry.
            ["tags", "a"], ["tags", "c"],
            // And the file input's own fake path stays out of the files' name.
        ]);
        // The browser writes the multipart boundary: no Content-Type of ours.
        assert.equal(new Headers(s.requests[0].headers).get("Content-Type"), null);
    });

    test("a payload id that names no node sends the files alone", async () => {
        const s = screen();
        await s.bus.dispatch({ url: "/files", behavior: "UPLOAD", payload: "gone" }, s.zone, files());

        assert.equal(s.requests[0].method, "POST");
        assert.deepEqual(pairs(s.requests[0].body), [["files", "file:a.txt"], ["files", "file:b.txt"]]);
    });

    test("no files, no request — with or without a payload", async () => {
        const s = screen();
        await s.bus.dispatch({ url: "/files", behavior: "UPLOAD", payload: "options" }, s.zone, []);
        assert.equal(s.requests.length, 0);
    });
});
