/**
 * UiField.suggest(trigger, suggestions) in the browser — the list a field
 * carries itself and offers behind a trigger character: when it is due, which
 * entries fit and in what order, the markup both renderers write, and the
 * keys, the click and the pick on a page of its own (wireSuggest sets up its
 * listeners once per module instance, and this file's stand-in document is
 * the page).
 */
import { test, describe } from "node:test";
import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import path from "node:path";
import { El, installControls } from "./support/mini-dom.mjs";

const DIST = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../../target/ts-dist");

installControls();
const Textarea = globalThis.HTMLTextAreaElement;
const listeners = {};
const body = new El("body");
/**
 * An element the page made: on the page only once it hangs under the body, so
 * the list is put there — and emptied when its markup is, as a DOM does.
 */
class Made extends El {
    get isConnected() { return body.contains(this); }
    get innerHTML() { return super.innerHTML; }
    set innerHTML(v) { super.innerHTML = v; if (v === "") for (const c of [...this.children]) c.remove(); }
}
globalThis.window = { innerWidth: 1000, innerHeight: 800, addEventListener() { } };
globalThis.document = {
    body, activeElement: null,
    createElement: (t) => new Made(t),
    addEventListener: (type, fn) => { (listeners[type] ??= []).push(fn); },
};
const {
    commandQuery, filterSuggestions, replaceCommand, parseSuggestionList, wireSuggest, leaveSuggest,
} = await import(`${DIST}/renderers/suggest.js`);
const { createDefaultRenderer } = await import(`${DIST}/renderer.js`);

// ── When the list is due ────────────────────────────────────────────────────

describe("what stands behind the trigger", () => {
    test("the text starts with the trigger and the caret is in that first word", () => {
        assert.equal(commandQuery("/", 1, "/"), "");
        assert.equal(commandQuery("/com", 4, "/"), "com");
        // The caret inside the word still asks about the whole word.
        assert.equal(commandQuery("/compress", 3, "/"), "compress");
    });

    test("not without the trigger at the start, nor once whitespace was typed", () => {
        assert.equal(commandQuery("", 0, "/"), null);
        assert.equal(commandQuery("see /com", 8, "/"), null);
        assert.equal(commandQuery(" /com", 5, "/"), null);
        assert.equal(commandQuery("/com ", 5, "/"), null);
        assert.equal(commandQuery("/com\nmore", 9, "/"), null);
        assert.equal(commandQuery("/com", 0, "/"), null);
    });

    test("the caret back in the first word of a longer text asks again", () => {
        assert.equal(commandQuery("/com the rest", 2, "/"), "com");
    });
});

// ── Which entries fit ───────────────────────────────────────────────────────

const entry = (value, extra = {}) => ({ value, label: value, ...extra });
const values = (items) => items.map(i => i.value);

describe("the entries that fit", () => {
    const list = [entry("/decompress"), entry("/compress"), entry("/clear"), entry("/fork", { label: "Compare as child" })];

    test("nothing typed: all of them, as given", () => {
        assert.deepEqual(values(filterSuggestions(list, "", "/")), ["/decompress", "/compress", "/clear", "/fork"]);
    });

    test("those that start with it first, then those that contain it; case and trigger aside", () => {
        assert.deepEqual(values(filterSuggestions(list, "COMP", "/")), ["/compress", "/fork", "/decompress"]);
        assert.deepEqual(values(filterSuggestions(list, "c", "/")), ["/compress", "/clear", "/fork", "/decompress"]);
    });

    test("the label counts as the value does", () => {
        assert.deepEqual(values(filterSuggestions(list, "child", "/")), ["/fork"]);
    });

    test("nothing fits: none", () => {
        assert.deepEqual(filterSuggestions(list, "zzz", "/"), []);
    });

    test("the entries of a group stay together, the group of the best entry first", () => {
        const grouped = [
            entry("/decompress", { group: "Commands" }), entry("/review", { group: "Skills" }),
            entry("/clear", { group: "Commands" }), entry("/compare", { group: "Skills" }),
        ];
        assert.deepEqual(values(filterSuggestions(grouped, "", "/")), ["/decompress", "/clear", "/review", "/compare"]);
        assert.deepEqual(values(filterSuggestions(grouped, "com", "/")), ["/compare", "/decompress"]);
        assert.deepEqual(values(filterSuggestions(grouped, "c", "/")), ["/clear", "/decompress", "/compare"]);
    });
});

test("a pick replaces the first word, a space after it, the rest kept", () => {
    assert.deepEqual(replaceCommand("/com", "/compress"), { value: "/compress ", caret: 10 });
    assert.deepEqual(replaceCommand("/com  the rest", "/compress"), { value: "/compress the rest", caret: 10 });
});

test("the list as the attribute carries it: entries with a value, the label defaulting to it", () => {
    assert.deepEqual(parseSuggestionList('[{"value":"/a","label":"A","description":"does a","group":"G"},{"value":"/b"},{"label":"none"},null]'), [
        { value: "/a", label: "A", detail: "does a", group: "G" },
        { value: "/b", label: "/b" },
    ]);
    assert.deepEqual(parseSuggestionList(null), []);
    assert.deepEqual(parseSuggestionList("{broken"), []);
});

// ── Markup ──────────────────────────────────────────────────────────────────

const render = (node) => createDefaultRenderer().render(node);
const COMBOBOX = ' autocomplete="off" role="combobox" aria-autocomplete="list" aria-expanded="false"';
/** The same field and the same attributes FieldSuggestionListRenderTest holds the server to. */
const composer = (extra) => ({
    type: "field", id: "message", label: "Message", fieldType: "TEXTAREA", editable: true, suggestTrigger: "/",
    suggestions: [
        { value: "/compress", description: "Shorten the conversation", group: "Commands" },
        { value: "/review", label: "/review", group: "Skills" },
        { value: "/x", label: "R&D über it's" },
        { label: "no value" },
    ],
    ...extra,
});
const LIST = ` data-sui-suggest-trigger="/" data-sui-suggestions='[{"value":"/compress","description":"Shorten the conversation","group":"Commands"},{"value":"/review","group":"Skills"},{"value":"/x","label":"R&amp;D über it&#39;s"}]'`;

describe("the markup", () => {
    test("a TEXTAREA carries the trigger and its entries, before the submit marker", () => {
        const html = render(composer({ submitOnEnter: true }));
        assert.ok(html.includes(`<textarea id="message__input" name="message" rows="4"${COMBOBOX}${LIST} data-submit-on-enter="true"></textarea>`), html);
    });

    test("a TEXT field too, and after the url of a field that also asks the server", () => {
        const html = render(composer({ fieldType: "TEXT", suggest: { url: "/s" } }));
        assert.ok(html.includes(`placeholder=""${COMBOBOX} data-sui-suggest="/s"${LIST}>`), html);
    });

    test("no list where it does not apply: read-only, no trigger, no entries, other types", () => {
        for (const f of [
            composer({ editable: false }),
            composer({ suggestTrigger: "" }),
            composer({ suggestions: [] }),
            composer({ suggestions: [{ label: "no value" }] }),
            composer({ fieldType: "NUMBER" }),
            composer({ fieldType: "SELECT", options: [] }),
        ]) {
            assert.doesNotMatch(render(f), /data-sui-suggest|combobox/, JSON.stringify(f));
        }
    });

    test("a field without suggestions is drawn as it always was", () => {
        const html = render({ type: "field", id: "message", label: "Message", fieldType: "TEXTAREA", editable: true, submitOnEnter: true });
        assert.ok(html.includes('<textarea id="message__input" name="message" rows="4" data-submit-on-enter="true"></textarea>'), html);
    });
});

// ── On the page ─────────────────────────────────────────────────────────────

const ENTRIES = JSON.stringify([
    { value: "/compress", description: "Shorten the conversation", group: "Commands" },
    { value: "/clear", group: "Commands" },
    { value: "/review", description: "Review the changes", group: "Skills" },
]);

/** A chat composer on the page, focused. */
function composerOnPage(attrs = {}) {
    for (const stale of [...body.children]) stale.remove();
    const control = new Textarea("textarea", { id: "message__input", name: "message", value: "",
        "data-sui-suggest-trigger": "/", "data-sui-suggestions": ENTRIES, "data-submit-on-enter": "true", ...attrs });
    body.appendChild(new El("div", { class: "sui-field" }, [control]));
    wireSuggest(body);
    document.activeElement = control;
    return control;
}

/** The user typed: the value is set, the caret at its end, and the page hears the input. */
function type(control, value) {
    control.value = value;
    control.selectionStart = value.length;
    for (const fn of listeners.input ?? []) fn({ type: "input", target: control });
}

/** A keydown as the browser sends it, recording whether the page took it. */
function key(control, k, shift = false) {
    const e = { type: "keydown", key: k, shiftKey: shift, target: control, defaultPrevented: false, stopped: false,
        preventDefault() { this.defaultPrevented = true; }, stopPropagation() { this.stopped = true; } };
    for (const fn of listeners.keydown ?? []) fn(e);
    return e;
}

const list = () => body.querySelector(".sui-suggest-list");
const options = () => list()?.querySelectorAll('[role="option"]') ?? [];
const shown = () => options().map(o => o.querySelector(".sui-suggest-label").textContent);
const marked = () => options().filter(o => o.getAttribute("aria-selected") === "true").map(o => o.querySelector(".sui-suggest-label").textContent);

describe("a chat composer", () => {
    test("the trigger opens the list: a listbox the field controls, the first entry marked, groups headed", () => {
        const control = composerOnPage();
        type(control, "/");
        assert.equal(control.getAttribute("aria-expanded"), "true");
        assert.equal(control.getAttribute("aria-controls"), "message__input__suggest");
        assert.equal(list().id, "message__input__suggest");
        assert.equal(list().getAttribute("role"), "listbox");
        assert.deepEqual(shown(), ["/compress", "/clear", "/review"]);
        assert.deepEqual(marked(), ["/compress"]);
        assert.equal(control.getAttribute("aria-activedescendant"), options()[0].id);
        assert.deepEqual(list().children.map(c => c.getAttribute("role") === "option" ? "option" : c.textContent),
            ["Commands", "option", "option", "Skills", "option"]);
        assert.equal(options()[0].querySelector(".sui-suggest-detail").textContent, "Shorten the conversation");
        assert.equal(options()[1].querySelector(".sui-suggest-detail"), null);
    });

    test("typing on filters; nothing that fits closes it", () => {
        const control = composerOnPage();
        type(control, "/c");
        assert.deepEqual(shown(), ["/compress", "/clear"]);
        type(control, "/re");
        assert.deepEqual(shown(), ["/review", "/compress"]);
        type(control, "/zzz");
        assert.equal(list(), null);
        assert.equal(control.getAttribute("aria-expanded"), "false");
    });

    test("text that does not start with the trigger opens nothing", () => {
        const control = composerOnPage();
        type(control, "hello /c");
        assert.equal(list(), null);
        assert.equal(key(control, "Enter").defaultPrevented, false);
    });

    test("the arrows move the mark and wrap", () => {
        const control = composerOnPage();
        type(control, "/");
        assert.equal(key(control, "ArrowDown").defaultPrevented, true);
        assert.deepEqual(marked(), ["/clear"]);
        key(control, "ArrowDown");
        key(control, "ArrowDown");
        assert.deepEqual(marked(), ["/compress"]);
        key(control, "ArrowUp");
        assert.deepEqual(marked(), ["/review"]);
        assert.equal(control.getAttribute("aria-activedescendant"), options()[2].id);
    });

    test("Enter picks and is kept from the form; with the list closed it is the form's again", () => {
        const control = composerOnPage();
        const heard = [];
        control.addEventListener("input", () => heard.push("input"));
        control.addEventListener("change", () => heard.push("change"));
        type(control, "/cl");
        const enter = key(control, "Enter");
        assert.equal(enter.defaultPrevented, true);
        assert.equal(enter.stopped, true);
        assert.equal(control.value, "/clear ");
        assert.deepEqual(heard, ["input"]);
        assert.equal(list(), null);
        assert.equal(control.getAttribute("aria-expanded"), "false");
        assert.equal(control.getAttribute("aria-activedescendant"), null);

        const submit = key(control, "Enter");
        assert.equal(submit.defaultPrevented, false);
        assert.equal(submit.stopped, false);
    });

    test("Tab picks the marked entry; Shift+Tab is left alone", () => {
        const control = composerOnPage();
        type(control, "/");
        assert.equal(key(control, "Tab", true).defaultPrevented, false);
        key(control, "ArrowUp");
        assert.equal(key(control, "Tab").defaultPrevented, true);
        assert.equal(control.value, "/review ");
    });

    test("Escape closes and leaves the text; the next keystroke opens it again", () => {
        const control = composerOnPage();
        type(control, "/co");
        const escape = key(control, "Escape");
        assert.equal(escape.defaultPrevented, true);
        assert.equal(escape.stopped, true);
        assert.equal(list(), null);
        assert.equal(control.value, "/co");
        assert.equal(key(control, "Enter").defaultPrevented, false);
        type(control, "/com");
        assert.deepEqual(shown(), ["/compress"]);
    });

    test("a click on an entry picks it and keeps the focus in the field", () => {
        const control = composerOnPage();
        type(control, "/");
        const e = { type: "mousedown", target: options()[2].querySelector(".sui-suggest-label"), defaultPrevented: false,
            preventDefault() { this.defaultPrevented = true; } };
        for (const fn of listeners.mousedown ?? []) fn(e);
        assert.equal(e.defaultPrevented, true);
        assert.equal(control.value, "/review ");
        assert.equal(list(), null);
    });

    test("whitespace after the first word closes it", () => {
        const control = composerOnPage();
        type(control, "/compress");
        assert.deepEqual(shown(), ["/compress"]);
        type(control, "/compress ");
        assert.equal(list(), null);
        type(control, "/compress now");
        assert.equal(list(), null);
    });

    test("leaving the field closes it", () => {
        const control = composerOnPage();
        type(control, "/");
        leaveSuggest(control);
        assert.equal(list(), null);
        assert.equal(control.value, "/");
    });

    test("a field drawn again keeps working with one list, and reads the entries it now has", () => {
        const control = composerOnPage();
        type(control, "/");
        wireSuggest(body);
        wireSuggest(body);
        assert.equal(listeners.input.length, 1);
        assert.equal(listeners.keydown.length, 1);
        control.setAttribute("data-sui-suggestions", JSON.stringify([{ value: "/fork" }]));
        type(control, "/f");
        assert.equal(body.querySelectorAll(".sui-suggest-list").length, 1);
        assert.deepEqual(shown(), ["/fork"]);
    });

    test("the server's suggestions answer when the text does not start with the trigger", async () => {
        const requests = [];
        const control = composerOnPage({ "data-sui-suggest": "/people", "data-sui-suggest-debounce": "0" });
        wireSuggest(body, () => async (url) => {
            requests.push(url);
            return { ok: true, json: async () => [{ value: "anna" }] };
        });
        type(control, "/c");
        assert.deepEqual(shown(), ["/compress", "/clear"]);
        type(control, "an");
        assert.equal(list(), null);
        await new Promise(r => setTimeout(r, 5));
        assert.deepEqual(requests, ["/people?q=an"]);
        assert.deepEqual(shown(), ["anna"]);
        // Free text again: nothing is marked, Enter is the form's.
        assert.equal(key(control, "Enter").defaultPrevented, false);
    });
});
