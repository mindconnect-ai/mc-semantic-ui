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
            { node: "n 1", from: "shop", to: "", index: 2 });
        assert.deepEqual(t, { url: "/m/move?node=n%201&from=shop&to=&index=2", method: "POST", behavior: "APPLY_RESPONSE" });
    });

    test("the toggle trigger says which branch and whether it is folded now", () => {
        const t = ext.toggleTrigger({ url: "/m/fold/{node}?collapsed={collapsed}", method: "POST" }, { node: "a/b", collapsed: true });
        assert.deepEqual(t, { url: "/m/fold/a%2Fb?collapsed=true", method: "POST" });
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
