/**
 * A patch to a table row redraws that row and nothing else. The other rows
 * keep their elements — and with them what the user typed into a row being
 * edited, the focus and the scroll container — while the table's model (its
 * data-node, the model index, the copy of the tree) learns every change, so a
 * later redraw shows it.
 *
 * Against the compiled output and a stub DOM that parses markup
 * (support/html-dom.mjs): a redraw shows up as new element objects, the way it
 * does in a browser with the fallback morpher.
 */
import { test, describe, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import path from "node:path";
import { installHtmlDom } from "./support/html-dom.mjs";

const DIST = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../../target/ts-dist");

installHtmlDom();
const { SuiRenderer, installDefaultHandlers } = await import(`${DIST}/renderer.js`);

const field = (id, value) => ({ type: "field", id, fieldType: "TEXT", editable: true, value });

/** Products, p2 being edited in its row: fields in the name and price cells, Save in the edit column. */
function products() {
    return {
        type: "table", id: "products", maxHeight: "200px",
        selectMode: "MULTI", selectedRowIds: ["p3"], selectedRowId: "p3",
        sortColumn: "name", sortDirection: "ASC",
        sortTrigger: { url: "/sort/{column}/{direction}", method: "POST" },
        pagination: { page: 1, size: 3, total: 9, pageTrigger: { url: "/page/{page}", method: "POST" } },
        rowActions: [{ type: "action", id: "del", label: "Delete", onClick: { url: "/delete/{id}", method: "POST" } }],
        columns: [
            { type: "column", id: "c-name", dataKey: "name", label: "Name", sortable: true },
            { type: "column", id: "c-price", dataKey: "price", label: "Price" },
            { type: "column", id: "c-edit", dataKey: "edit", label: "",
              cellTemplate: { type: "action", id: "edit", label: "Edit", onClick: { url: "/edit/{id}", method: "POST" } } },
        ],
        rows: [
            { type: "row", id: "p1", data: { name: "Runner", price: "10" } },
            { type: "row", id: "p2", data: { name: "Trail", price: "20" },
              cells: {
                  name: field("products.name", "Trail"),
                  price: field("products.price", "20"),
                  edit: { type: "action", id: "products.save", label: "Save", onClick: { url: "/save", method: "POST" } },
              } },
            { type: "row", id: "p3", data: { name: "Sprint", price: "30" } },
        ],
    };
}

const byId = (id) => document.getElementById(id);
const input = (name) => document.body.querySelector(`input[name="${name}"]`);
const rowIds = () => byId("products").querySelectorAll("tr[id]").map(tr => tr.id);
const tableModel = () => JSON.parse(byId("products").getAttribute("data-node"));

describe("a patch to a table row", () => {
    let renderer;

    /** Mounts the table and types into p2's fields, the price last, so it has focus. */
    function mountAndType(table = products()) {
        installHtmlDom();
        renderer = new SuiRenderer(document.body);
        installDefaultHandlers(renderer);
        renderer.animatePatches = false;
        renderer.setMorpher((target, html, mode) => {
            if (mode === "outerHTML") target.outerHTML = html; else target.innerHTML = html;
        });
        // What the event bus installs: the named controls below an element.
        renderer.setInputReader(root => Object.fromEntries(
            root.querySelectorAll("input[name]").filter(i => i.type === "text").map(i => [i.name, i.value])));
        renderer.mount(table);
        input("products.name").value = "Trail Pro";
        input("products.price").value = "25";
        input("products.price").focus();
    }

    const patch = (...patches) => renderer.applyPatch({ patches });

    /** The elements a redraw of the edited row would replace. */
    function editedRow() {
        return {
            tr: byId("p2"), name: input("products.name"), price: input("products.price"),
            scroller: byId("products").querySelector(".sui-table-scroll"),
        };
    }

    function assertEditedRowUntouched(before) {
        const after = editedRow();
        assert.equal(after.tr, before.tr, "the edited row is the same element");
        assert.equal(after.name, before.name, "its name input is the same element");
        assert.equal(after.price, before.price, "its price input is the same element");
        assert.equal(after.scroller, before.scroller, "the scroll container is the same element");
        assert.equal(after.name.value, "Trail Pro");
        assert.equal(after.price.value, "25");
        assert.equal(document.activeElement, before.price, "the focus stays in the price field");
    }

    beforeEach(() => mountAndType());

    test("a MERGE on another row leaves the edited row, its input and focus alone", () => {
        const before = editedRow();
        const p1 = byId("p1");
        const p1Delete = byId("del__p1");

        patch({ op: "MERGE", targetId: "p1", attributes: { data: { name: "Runner X", price: "10" } } });

        assertEditedRowUntouched(before);
        assert.equal(byId("p1"), p1, "the merged row keeps its <tr>");
        assert.equal(byId("del__p1"), p1Delete, "and its cells that did not change");
        assert.match(byId("p1").textContent, /Runner X/);
        assert.equal(tableModel().rows[0].data.name, "Runner X");
    });

    test("APPEND of rows adds them at the end and leaves the rows there alone", () => {
        const before = editedRow();
        const p1 = byId("p1");

        patch(
            { op: "APPEND", targetId: "products", node: { type: "row", id: "p4", data: { name: "Hiker", price: "40" } } },
            { op: "APPEND", targetId: "products", node: { type: "row", id: "p5", data: { name: "Walker", price: "50" } } },
        );

        assertEditedRowUntouched(before);
        assert.equal(byId("p1"), p1);
        assert.deepEqual(rowIds(), ["p1", "p2", "p3", "p4", "p5"]);
        // The new rows are drawn like the others: their row action and cellTemplate carry their id.
        assert.equal(JSON.parse(byId("del__p5").getAttribute("data-trigger")).url, "/delete/p5");
        assert.equal(JSON.parse(byId("edit__p5").getAttribute("data-trigger")).url, "/edit/p5");
        assert.equal(byId("p5").querySelector('input[type="checkbox"]').value, "p5");
        assert.deepEqual(tableModel().rows.map(r => r.id), ["p1", "p2", "p3", "p4", "p5"]);
    });

    test("a MERGE of the edited row's cells that only adds an error keeps what was typed", () => {
        // The invalid save: the server answers with the row's cells, the price now with an error.
        const before = editedRow();
        const cells = products().rows[1].cells;
        cells.price = { ...cells.price, validationError: "Not a price." };

        patch({ op: "MERGE", targetId: "p2", attributes: { cells } });

        assert.equal(byId("p2"), before.tr);
        assert.equal(input("products.name"), before.name, "the cell that did not change is not redrawn");
        assert.equal(input("products.name").value, "Trail Pro");
        assert.equal(input("products.price").value, "25", "the redrawn field shows what was typed");
        assert.match(byId("products.price").textContent, /Not a price\./);
        assert.equal(tableModel().rows[1].cells.price.validationError, "Not a price.");
    });

    test("a MERGE that changes a field's value shows the server's value", () => {
        const cells = products().rows[1].cells;
        cells.price = { ...cells.price, value: "19.90" };

        patch({ op: "MERGE", targetId: "p2", attributes: { cells } });

        assert.equal(input("products.price").value, "19.90");
        assert.equal(input("products.name").value, "Trail Pro");
    });

    test("REMOVE of one row and REPLACE of another in one patch leave the edited row alone", () => {
        const before = editedRow();

        patch(
            { op: "REMOVE", targetId: "p1" },
            { op: "REPLACE", targetId: "p3", node: { type: "row", id: "p3", data: { name: "Sprint II", price: "31" } } },
        );

        assertEditedRowUntouched(before);
        assert.deepEqual(rowIds(), ["p2", "p3"]);
        assert.match(byId("p3").textContent, /Sprint II/);
        assert.deepEqual(tableModel().rows.map(r => r.id), ["p2", "p3"]);
        assert.equal(renderer.modelOf("p1"), undefined);
    });

    test("leaving edit mode redraws that row only", () => {
        const p1 = byId("p1"), p3 = byId("p3");

        patch({ op: "MERGE", targetId: "p2", attributes: { cells: null, data: { name: "Trail Pro", price: "25" } } });

        assert.equal(byId("p1"), p1);
        assert.equal(byId("p3"), p3);
        assert.equal(input("products.name"), null);
        assert.match(byId("p2").textContent, /Trail Pro/);
        assert.ok(byId("edit__p2"), "the Edit button is back");
    });

    test("a MERGE on a field inside a cell patches that field, and the table's model with it", () => {
        const before = editedRow();

        patch({ op: "MERGE", targetId: "products.price", attributes: { validationError: "Not a price." } });

        assert.equal(byId("p2"), before.tr);
        assert.equal(input("products.name"), before.name);
        assert.equal(input("products.price").value, "25");
        assert.match(byId("products.price").textContent, /Not a price\./);
        assert.equal(tableModel().rows[1].cells.price.validationError, "Not a price.");

        // A later patch on the row draws from that model: the error stays.
        patch({ op: "MERGE", targetId: "p2", attributes: { data: { name: "Trail", price: "21" } } });
        assert.match(byId("products.price").textContent, /Not a price\./);
        assert.equal(input("products.name").value, "Trail Pro");
    });

    test("selection, sort, pagination and row actions stay right, and a later redraw shows the patched rows", () => {
        patch(
            { op: "MERGE", targetId: "p1", attributes: { data: { name: "Runner X", price: "10" } } },
            { op: "APPEND", targetId: "products", node: { type: "row", id: "p4", data: { name: "Hiker", price: "40" } } },
            { op: "MERGE", targetId: "p2", attributes: { cells: null } },
        );
        assert.equal(byId("p3").getAttribute("class"), "sui-row--selected");
        assert.ok(byId("p3").querySelector('input[type="checkbox"]').checked);
        assert.ok(!byId("p1").querySelector('input[type="checkbox"]').checked);

        // The table redrawn as a whole, from the model it now has (what a server sort or page answer does).
        patch({ op: "MERGE", targetId: "products", attributes: { pagination: { page: 2, size: 3, total: 9, pageTrigger: { url: "/page/{page}", method: "POST" } } } });

        assert.deepEqual(rowIds(), ["p1", "p2", "p3", "p4"]);
        assert.match(byId("p1").textContent, /Runner X/);
        assert.match(byId("p4").textContent, /Hiker/);
        assert.equal(input("products.name"), null);
        assert.equal(byId("p3").getAttribute("class"), "sui-row--selected");
        assert.equal(byId("c-name").getAttribute("aria-sort"), "ascending");
        assert.equal(JSON.parse(byId("del__p4").getAttribute("data-trigger")).url, "/delete/p4");
        assert.deepEqual(renderer.nodeById("products").rows.map(r => r.id), ["p1", "p2", "p3", "p4"]);
        assert.equal(renderer.nodeById("p1").data.name, "Runner X");
    });

    test("REMOVE of the last row shows the empty table, and APPEND takes it away again", () => {
        patch({ op: "REMOVE", targetId: "p1" }, { op: "REMOVE", targetId: "p2" }, { op: "REMOVE", targetId: "p3" });
        assert.ok(byId("products").querySelector(".sui-table-empty"));

        patch({ op: "APPEND", targetId: "products", node: { type: "row", id: "p9", data: { name: "New", price: "1" } } });
        assert.equal(byId("products").querySelector(".sui-table-empty"), null);
        assert.deepEqual(rowIds(), ["p9"]);
    });
});

/** What SuiServerRenderer writes for a table with p2 in edit mode — the page the SPA takes over. */
const SSR_TABLE = `<div class="sui-table" id="products" data-sui="table" data-node='{&quot;type&quot;:&quot;table&quot;,&quot;id&quot;:&quot;products&quot;,&quot;columns&quot;:[{&quot;type&quot;:&quot;column&quot;,&quot;id&quot;:&quot;c-name&quot;,&quot;label&quot;:&quot;Name&quot;,&quot;dataKey&quot;:&quot;name&quot;,&quot;sortable&quot;:false},{&quot;type&quot;:&quot;column&quot;,&quot;id&quot;:&quot;c-price&quot;,&quot;label&quot;:&quot;Price&quot;,&quot;dataKey&quot;:&quot;price&quot;,&quot;sortable&quot;:false}],&quot;rows&quot;:[{&quot;type&quot;:&quot;row&quot;,&quot;id&quot;:&quot;p1&quot;,&quot;data&quot;:{&quot;name&quot;:&quot;Runner&quot;,&quot;price&quot;:&quot;10&quot;}},{&quot;type&quot;:&quot;row&quot;,&quot;id&quot;:&quot;p2&quot;,&quot;data&quot;:{&quot;name&quot;:&quot;Trail&quot;,&quot;price&quot;:&quot;20&quot;},&quot;cells&quot;:{&quot;name&quot;:{&quot;type&quot;:&quot;field&quot;,&quot;id&quot;:&quot;products.name&quot;,&quot;fieldType&quot;:&quot;TEXT&quot;,&quot;value&quot;:&quot;Trail&quot;,&quot;editable&quot;:true,&quot;required&quot;:false,&quot;submitOnEnter&quot;:false,&quot;submitOnChange&quot;:false,&quot;multiple&quot;:false,&quot;expanded&quot;:false,&quot;orderable&quot;:false},&quot;price&quot;:{&quot;type&quot;:&quot;field&quot;,&quot;id&quot;:&quot;products.price&quot;,&quot;fieldType&quot;:&quot;TEXT&quot;,&quot;value&quot;:&quot;20&quot;,&quot;editable&quot;:true,&quot;required&quot;:false,&quot;submitOnEnter&quot;:false,&quot;submitOnChange&quot;:false,&quot;multiple&quot;:false,&quot;expanded&quot;:false,&quot;orderable&quot;:false}}}],&quot;actions&quot;:[],&quot;rowActions&quot;:[{&quot;type&quot;:&quot;action&quot;,&quot;id&quot;:&quot;del&quot;,&quot;onClick&quot;:{&quot;url&quot;:&quot;/delete/{id}&quot;,&quot;method&quot;:&quot;POST&quot;},&quot;label&quot;:&quot;Delete&quot;,&quot;enabled&quot;:true,&quot;loading&quot;:false}],&quot;selectMode&quot;:&quot;NONE&quot;,&quot;selectedRowIds&quot;:[],&quot;stackOnMobile&quot;:false,&quot;maxHeight&quot;:&quot;200px&quot;}'>
  <div class="sui-table-scroll sui-table-scroll--capped" style="max-height:200px">
  <table>
    <thead><tr>
      <th id="c-name">Name</th><th id="c-price">Price</th>
      <th></th>
    </tr></thead>
    <tbody>
      <tr id="p1">
        <td data-label="Name">Runner</td><td data-label="Price">10</td>
        <td class="sui-table-row-actions"><form id="del__p1" method="post" action="/delete/p1" data-trigger='{"url":"/delete/p1","method":"POST"}' class="sui-ssr-form"><button type="submit" class="sui-btn sui-btn--secondary" data-action="del" title="Delete">Delete</button></form></td>
      </tr>
      <tr id="p2">
        <td data-label="Name">
<div class="sui-field " id="products.name" data-field="products.name">
  <label for="products.name__input"></label><input type="text" id="products.name__input" name="products.name" value="Trail" placeholder="" data-sui-type="TEXT"></div>
</td><td data-label="Price">
<div class="sui-field " id="products.price" data-field="products.price">
  <label for="products.price__input"></label><input type="text" id="products.price__input" name="products.price" value="20" placeholder="" data-sui-type="TEXT"></div>
</td>
        <td class="sui-table-row-actions"><form id="del__p2" method="post" action="/delete/p2" data-trigger='{"url":"/delete/p2","method":"POST"}' class="sui-ssr-form"><button type="submit" class="sui-btn sui-btn--secondary" data-action="del" title="Delete">Delete</button></form></td>
      </tr>
    </tbody>
  </table>
  </div>
</div>`;

describe("a server-rendered table taken over by the SPA", () => {
    test("is patched row by row too", () => {
        installHtmlDom(SSR_TABLE);
        const renderer = new SuiRenderer(document.body);
        installDefaultHandlers(renderer);
        renderer.animatePatches = false;
        renderer.setMorpher((target, html, mode) => {
            if (mode === "outerHTML") target.outerHTML = html; else target.innerHTML = html;
        });
        renderer.setInputReader(root => Object.fromEntries(
            root.querySelectorAll("input[name]").map(i => [i.name, i.value])));
        const p2 = byId("p2");
        const name = input("products.name");
        name.value = "Trail Pro";
        name.focus();

        renderer.applyPatch({ patches: [
            { op: "MERGE", targetId: "p1", attributes: { data: { name: "Runner X", price: "10" } } },
            { op: "APPEND", targetId: "products", node: { type: "row", id: "p3", data: { name: "Sprint", price: "30" } } },
        ] });

        assert.equal(byId("p2"), p2);
        assert.equal(input("products.name"), name);
        assert.equal(name.value, "Trail Pro");
        assert.equal(document.activeElement, name);
        assert.match(byId("p1").textContent, /Runner X/);
        assert.deepEqual(rowIds(), ["p1", "p2", "p3"]);
        assert.equal(JSON.parse(byId("del__p3").getAttribute("data-trigger")).url, "/delete/p3");
    });
});
