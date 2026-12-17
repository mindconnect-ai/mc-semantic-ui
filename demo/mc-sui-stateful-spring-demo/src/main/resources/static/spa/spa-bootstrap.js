/*
 * Turns the server-rendered page into the SPA: the core SuiEventBus takes over
 * #sui-root, every listener's trigger becomes a fetch answered by a UiPatch,
 * and the page's push stream is opened. Nothing here knows about Spring.
 */
import { SuiRenderer, installDefaultHandlers } from "/sui/renderer.js";
import { SuiEventBus } from "/sui/eventbus.js";

const root = document.getElementById("sui-root");
const bus = new SuiEventBus(installDefaultHandlers(new SuiRenderer(root)), root);
bus.setFetcher((input, init = {}) => {
    const headers = new Headers(init.headers ?? {});
    headers.set("Accept", "application/json");
    return fetch(input, { ...init, headers, credentials: "same-origin" });
});
