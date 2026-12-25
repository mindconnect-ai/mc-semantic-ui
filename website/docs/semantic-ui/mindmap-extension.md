---
title: Mindmap extension
sidebar_position: 6
---

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

# The mindmap extension

**`mc-semantic-ui-ext-mindmap` brings a tree drawn sideways**: each node left
of its branches, joined to them by lines, so a whole structure — the features
of a product, the parts of a plan — is seen at once. And the two things a page
cannot do without JavaScript: a branch folded away and opened again, and a
branch dragged to another place, with the server told where it went.

Like the [kanban extension](./kanban-extension.md) it ships both halves: the
node types (`UiMindmap`, `UiMindmapNode`) *and* the painters — two Handlebars
templates for the server, a browser bundle that draws the same markup and adds
the folding and the dragging. Add the module and the map appears in the Java
model, in Jackson, in the browser renderer and in SSR at once.

## What you get

| | |
|---|---|
| Node types | `mindmap` (`UiMindmap`), `mindmap-node` (`UiMindmapNode`, with its children inside it) |
| Folding | the toggle on a node that has children hides them and shows them again; it says how many there are |
| Dragging | a node with everything under it: **onto** another node (it becomes that node's last child), onto the **upper or lower edge** of one (before or after it), onto the **map itself** (to the top) — HTML5 drag and drop, mouse and pen |
| The server hears | `onMove`, a trigger whose URL may carry `{node}`, `{from}`, `{to}` and `{index}`; and, if wanted, `onToggle` with `{node}` and `{collapsed}` |
| What a node can say | `title`, `description`, `badge`, `tags`, a `color` along its edge; `collapsed` to start folded, `locked` to stay where it is |
| Works without JavaScript | **yes** as a picture — the layout and the lines are CSS, rendered server-side; folding and dragging need the browser bundle |

## Install

:::tip With the asset registry
A Spring Boot host with the core's asset registry needs none of the browser
wiring below: the jar declares its files, and `installAll(renderer, bus)` from
`/sui/assets.js` installs it. See [the asset registry](./extension-assets.md).
:::

<Tabs groupId="ui-lang">
<TabItem value="java" label="Java / server-side">

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-ext-mindmap</artifactId>
  <version>0.7.1</version>
</dependency>
```

Nothing else to configure: the module ships its templates and registers its
node types through Spring Boot auto-configuration, or via `ServiceLoader` in a
plain-Java app.

```java
@GetMapping("/features")
public UiPage features() {
    var map = UiMindmap.of("features",
            UiMindmapNode.of("shop", "Shop",
                    UiMindmapNode.of("cart", "Cart").badge("3").color("#16a34a")
                            .onClick(UiTrigger.api("GET", "/features/cart")),
                    UiMindmapNode.of("checkout", "Checkout",
                            UiMindmapNode.of("pay", "Payment"),
                            UiMindmapNode.of("ship", "Shipping")).collapsed(true)))
        .onMove(UiTrigger.api("POST", "/features/move?node={node}&to={to}&index={index}"));
    return UiPage.of("/features", map);
}

@PostMapping("/features/move")
public UiPatch move(@RequestParam String node, @RequestParam String to, @RequestParam int index) {
    features.move(node, to.isEmpty() ? null : to, index);
    return UiPatch.toast("Moved.");          // or REPLACE the map, as it now is
}
```

</TabItem>
<TabItem value="browser" label="Browser">

```html
<link rel="stylesheet" href="/sui/sui.css">
<link rel="stylesheet" href="/sui-ext/mindmap/mindmap.css">

<script type="module">
  import { createDefaultRenderer } from "/sui/renderer.js";
  import { SuiEventBus } from "/sui/eventbus.js";
  import { install as installMindmap } from "/sui-ext/mindmap/extension.js";

  const root = document.getElementById("app");
  const renderer = createDefaultRenderer().attach(root);
  const bus = new SuiEventBus(renderer, root);
  installMindmap(renderer, { bus });   // registers the two handlers; drops and folds go through the bus

  bus.start("/features");
</script>
```

`installMindmap(renderer, { bus })` is scoped to that renderer. Hand it the bus
and a drop fires the map's `onMove` through it, the response applied like any
other. Without a bus the map still emits `sui-mindmap-move`
(`detail: { node, from, to, index }`) and `sui-mindmap-toggle`
(`detail: { node, collapsed }`), for an app that handles them itself.

</TabItem>
</Tabs>

## How a move reaches the server

The map does not send a body of its own. It takes the `onMove` trigger and
fills four placeholders in its URL at drop time:

| Placeholder | |
|---|---|
| `{node}` | the id of the node that was moved — everything under it went along |
| `{from}` | the id of the parent it left; empty for the top of the map |
| `{to}` | the id of the parent it landed under; empty for the top of the map |
| `{index}` | its position among that parent's children, zero-based |

The node moves in the page at once. Whatever the server answers settles it: a
toast, a patch, or — the simplest way to be sure the page shows what was
stored — the whole map again. **A move the server refuses is undone by
answering with the map as it is.**

A node is never dropped into its own branch, and a `locked` node is not picked
up — though other nodes can be dropped on it. `readOnly` on the map switches
dragging off altogether; branches still fold.

Where on a node the pointer is decides what a drop means: the upper quarter is
*before it*, the lower quarter *after it*, the middle *into it*. The map shows
which while the node is held — a line above or below, or a frame around.

## Folding

A node with children carries a toggle on the line to its branch, showing how
many children it has. `collapsed(true)` on a node starts it folded: the
children are in the page, not shown.

The map remembers what was folded **for the life of the tab** (in
`sessionStorage`, by the map's id and the node's), so a map the server draws
again — after a move, say — comes back as it was left, without the server
keeping anything. A server that wants to keep it longer sets `onToggle`, whose
URL may carry `{node}` and `{collapsed}` (`true` or `false`), and renders
`collapsed` accordingly next time.

A node dropped into a folded branch opens it: it would vanish otherwise.

## Styling

The layout is CSS alone — a branch is a flex row of the node and the column of
its children, the lines are borders of pseudo-elements — on the core's tokens,
so every theme applies. Three properties of its own:

| | |
|---|---|
| `--sui-mindmap-accent` | the colour along a node's left edge; a node's `color` sets it inline |
| `--sui-mindmap-gap` | how far a branch stands from its node (28px) |
| `--sui-mindmap-line` | the colour of the lines |

A `color` reaches the page only when it is plain colour syntax — a hex value,
a name, `rgb()`/`hsl()` or `var(--name)` — on the server and in the browser
alike.

## Not yet

The keyboard folds a branch (the toggle is a button) but does not move one;
touch dragging depends on the browser's own support for HTML5 drag and drop.
The map grows to the right and scrolls; it does not zoom or balance itself
around a centre.
