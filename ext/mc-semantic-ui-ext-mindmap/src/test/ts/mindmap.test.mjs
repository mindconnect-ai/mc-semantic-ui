/**
 * The browser painter and the server templates draw the same map.
 *
 * map.expected.html is the agreed markup for map.json; this test holds the
 * TypeScript renderer to it and MindmapSsrParityTest holds the Handlebars
 * templates to the same file. Whitespace between tags is ignored, because the
 * templates end in a newline. Runs against the compiled output in
 * target/ts-dist and the core's, so both must be built first.
 */
import { test, describe, before } from "node:test";
import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import { readFileSync } from "node:fs";
import path from "node:path";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const DIST = path.resolve(HERE, "../../../target/ts-dist");
const CORE_DIST = path.resolve(HERE, "../../../../../core/mc-semantic-ui-core/target/ts-dist");
const FIXTURES = path.resolve(HERE, "../resources/mindmap");

const tidy = (html) => html.replace(/>\s+</g, "><").trim();

describe("mindmap renderer", () => {
    let renderer, ext;

    before(async () => {
        const core = await import(`${CORE_DIST}/renderer.js`);
        ext = await import(`${DIST}/mindmap/extension.js`);
        renderer = core.createDefaultRenderer();
        ext.install(renderer);
    });

    test("draws map.json as map.expected.html", () => {
        const map = JSON.parse(readFileSync(path.join(FIXTURES, "map.json"), "utf8"));
        const expected = readFileSync(path.join(FIXTURES, "map.expected.html"), "utf8");
        assert.equal(tidy(renderer.render(map)), tidy(expected));
    });

    test("draws balanced.json as balanced.expected.html", () => {
        const map = JSON.parse(readFileSync(path.join(FIXTURES, "balanced.json"), "utf8"));
        const expected = readFileSync(path.join(FIXTURES, "balanced.expected.html"), "utf8");
        assert.equal(tidy(renderer.render(map)), tidy(expected));
    });

    test("a balanced map shares the children out: a side of its own holds, the rest go right first", () => {
        const child = (id, side) => ({ type: "mindmap-node", id, title: id, side });
        const { left, right } = ext.sides([child("a"), child("b", "LEFT"), child("c"), child("d"), child("e", "RIGHT")]);
        assert.deepEqual(right.map(n => n.id), ["a", "c", "e"]);
        assert.deepEqual(left.map(n => n.id), ["b", "d"]);
        assert.deepEqual(ext.sides([]), { left: [], right: [] });
        assert.deepEqual(ext.sides([child("x")]).right.map(n => n.id), ["x"]);
    });

    test("a node without children has nothing to fold", () => {
        const html = ext.renderMindmapNode({ type: "mindmap-node", id: "a", title: "A", collapsed: true }, renderer);
        assert.doesNotMatch(html, /sui-mindmap-toggle|aria-expanded/);
    });

    test("a folded branch is in the page and says how much is in it", () => {
        const html = renderer.render({ type: "mindmap-node", id: "a", title: "A", collapsed: true, children: [
            { type: "mindmap-node", id: "b", title: "B" }, { type: "mindmap-node", id: "c", title: "C" }] });
        assert.match(html, /class="sui-mindmap-item is-collapsed"/);
        assert.match(html, /aria-expanded="false"/);
        assert.match(html, /aria-label="Expand">2<\/button>/);
        assert.match(html, /id="c"/);
    });

    test("a locked node is not draggable, a plain one is", () => {
        assert.doesNotMatch(ext.renderMindmapNode({ type: "mindmap-node", id: "a", title: "A", locked: true }, renderer), /draggable/);
        assert.match(ext.renderMindmapNode({ type: "mindmap-node", id: "b", title: "B" }, renderer), /draggable="true"/);
    });

    test("only colour syntax reaches the style attribute", () => {
        const bad = ext.renderMindmapNode({ type: "mindmap-node", id: "a", title: "A", color: "red;background:url(https://ev.il)" }, renderer);
        assert.doesNotMatch(bad, /style=|ev\.il/);
        assert.match(ext.renderMindmapNode({ type: "mindmap-node", id: "b", title: "B", color: "rgb(1, 2, 3)" }, renderer),
            /style="--sui-mindmap-accent:rgb\(1, 2, 3\)"/);
    });

    test("the move trigger fills every placeholder and leaves the rest alone", () => {
        const t = ext.moveTrigger(
            { url: "/m/move?node={node}&from={from}&to={to}&index={index}", method: "POST", behavior: "APPLY_RESPONSE" },
            { node: "n 1", from: "shop", to: "", index: 2, side: "" });
        assert.deepEqual(t, { url: "/m/move?node=n%201&from=shop&to=&index=2", method: "POST", behavior: "APPLY_RESPONSE" });
        assert.equal(ext.moveTrigger({ url: "/m?side={side}" }, { node: "n", from: "", to: "r", index: 0, side: "left" }).url, "/m?side=left");
    });

    test("the toggle trigger says which branch and whether it is folded now", () => {
        const t = ext.toggleTrigger({ url: "/m/fold/{node}?collapsed={collapsed}", method: "POST" }, { node: "a/b", collapsed: true });
        assert.deepEqual(t, { url: "/m/fold/a%2Fb?collapsed=true", method: "POST" });
    });

    test("the add trigger carries what was typed and where", () => {
        const t = ext.addTrigger({ url: "/m/add?to={to}&index={index}&side={side}&title={title}", method: "POST" },
            { title: "Pay & go?", to: "cart", index: 1, side: "left" });
        assert.deepEqual(t, { url: "/m/add?to=cart&index=1&side=left&title=Pay%20%26%20go%3F", method: "POST" });
    });

    test("the rename trigger carries the node and its new title", () => {
        const t = ext.renameTrigger({ url: "/m/rename/{node}?title={title}", method: "POST" }, { node: "a/b", title: "Neu #1" });
        assert.deepEqual(t, { url: "/m/rename/a%2Fb?title=Neu%20%231", method: "POST" });
    });

    test("a node with details carries a button for them, and only such a node", () => {
        const html = ext.renderMindmapNode({ type: "mindmap-node", id: "a", title: "A", onDetails: { url: "/a", method: "GET" } }, renderer);
        assert.match(html, /data-details-trigger='\{"url":"\/a","method":"GET"\}'/);
        assert.match(html, /<button class="sui-mindmap-more" type="button" aria-label="Details">…<\/button>/);
        assert.doesNotMatch(html, /data-sui-on-click/);
        assert.doesNotMatch(ext.renderMindmapNode({ type: "mindmap-node", id: "b", title: "B" }, renderer), /sui-mindmap-more|details/);
    });

    test("the upper quarter of a node is before it, the lower after, the middle into it", () => {
        assert.equal(ext.dropPlace(2, 40), "before");
        assert.equal(ext.dropPlace(9.9, 40), "before");
        assert.equal(ext.dropPlace(10, 40), "into");
        assert.equal(ext.dropPlace(30, 40), "into");
        assert.equal(ext.dropPlace(31, 40), "after");
        assert.equal(ext.dropPlace(5, 0), "into");
    });
});
