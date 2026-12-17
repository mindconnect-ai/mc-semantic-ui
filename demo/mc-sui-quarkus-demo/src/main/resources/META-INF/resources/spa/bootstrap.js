// Turns the server-rendered page into a live SPA: from here on the bus fetches JSON.
import { SuiRenderer, installDefaultHandlers } from "/sui/renderer.js";
import { SuiEventBus } from "/sui/eventbus.js";

const root = document.getElementById("sui-root");
window.suiBus = new SuiEventBus(installDefaultHandlers(new SuiRenderer(root)), root);
