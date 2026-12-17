/**
 * A row may put a node into one of its cells (`row.cells[dataKey]`) — a field
 * to edit the value in, buttons — instead of the value, and instead of the
 * column's cellTemplate, for that row only.
 *
 * Runs against the compiled output in target/ts-dist, with a DOM stubbed just
 * far enough for the patch dispatcher, like merge-patch.test.mjs.
 */
import { test, describe, before, afterEach } from "node:test";
import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import path from "node:path";

const DIST = path.resolve(
    path.dirname(fileURLToPath(import.meta.url)), "../../../target/ts-dist");

let createDefaultRenderer;

function fakeElement() {
    return {
        innerHTML: "", outerHTML: "", hasAttribute: () => false, closest: () => null,
        parentElement: null, scrollTop: 0, scrollHeight: 0, clientHeight: 0,
        querySelectorAll: () => [], querySelector: () => null, remove: () => { },
    };
}

const table = () => ({
    type: "table", id: "products",
    columns: [
        { type: "column", id: "c-name", dataKey: "name", label: "Name" },
        { type: "column", id: "c-open", dataKey: "open", label: "",
          cellTemplate: { type: "text", id: "open", text: "open {id}" } },
    ],
    rows: [
        { type: "row", id: "p1", data: { name: "Runner" } },
        { type: "row", id: "p2", data: { name: "Trail" },
          cells: {
              name: { type: "field", id: "products.name", label: "Name", fieldType: "TEXT", editable: true,
                      value: "Trail", validationError: "Too short." },
              open: { type: "text", id: "products.saving", text: "editing" },
          } },
    ],
});

describe("node cells", () => {
    before(async () => {
        ({ createDefaultRenderer } = await import(path.join(DIST, "renderer.js")));
    });

    afterEach(() => {
        delete globalThis.document;
    });

    test("a row's node wins over its value and the column's template, for that row only", () => {
        const html = createDefaultRenderer().render(table());
        const [, , p1, p2] = html.split("<tr");

        assert.match(p1, />Runner</);
        assert.match(p1, /open p1/);
        assert.doesNotMatch(p1, /<input/);

        assert.match(p2, /<input[^>]*name="products\.name"/);
        assert.match(p2, /Too short\./);
        assert.match(p2, /editing/);
        assert.doesNotMatch(p2, /open p2/);
    });

    test("a merge that takes the cells away shows the values again", () => {
        const renderer = createDefaultRenderer();
        const model = table();
        renderer.seedModels(model);
        const wrapper = fakeElement();
        wrapper.getAttribute = (name) => name === "data-node" ? JSON.stringify(model) : null;
        wrapper.setAttribute = () => { };
        const row = { ...fakeElement(), children: [] };
        row.closest = (selector) => selector === '[data-sui="table"][data-node]' ? wrapper : null;
        globalThis.document = { getElementById: () => row };
        globalThis.requestAnimationFrame = () => 0;
        globalThis.getComputedStyle = () => ({ overflowY: "visible", overflowX: "visible" });

        renderer.applyPatch({ patches: [{ op: "MERGE", targetId: "p2", attributes: { cells: null } }] });

        assert.match(row.outerHTML, />Trail</);
        assert.match(row.outerHTML, /open p2/);
        assert.doesNotMatch(row.outerHTML, /<input/);
    });
});
