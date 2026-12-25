# CLAUDE.md

Guidance for Claude Code (claude.ai/code) when working in this repository.

## Project Overview

**semantic-ui** is a fast, dynamic server-side UI that also runs as a client
app: a typed JSON UI vocabulary (`UiNode` tree) that renders three ways from one
model — SSR HTML (no JS), a live SPA (TypeScript renderer + `SuiEventBus`), and
inside the visual editor. Java 21 + Spring Boot 3.5.x. Fully self-contained —
it does not depend on any other repo.

Read [README.md](README.md) first, and `doc/concept.md` for the long-form
rationale.

## Architecture (the one thing to internalize)

The same `UiNode` tree renders **twice**, and the two outputs must be
**identical markup**:

- **SPA renderer** — `core/mc-semantic-ui-core/src/main/ts/renderers/*.ts`, each
  registered in `renderer.ts` (`installDefaultHandlers`). `SuiEventBus`
  (`eventbus.ts`) upgrades a page to a live SPA and auto-runs the enhancers
  (menu state, tab overflow, menu-button popovers) after every render.
- **SSR renderer** — Handlebars templates `src/main/resources/templates/sui/{type}.hbs`,
  resolved by type name, driven by `SuiServerRenderer.java`.

When you add or change a node, update **both** renderers plus the model in all
three places:

- `src/main/java/.../ui/model/*.java` — the `UiNode` subtype. Jackson
  polymorphism is declared in `UiNode.java` via `@JsonSubTypes` (`type`
  discriminator). New subtype ⇒ add a `@JsonSubTypes.Type` entry.
- `src/main/ts/model.ts` — the mirroring TypeScript discriminated union.
- Editor metadata: `editor/mc-sui-editor/.../NodeRegistry.java`.

Keep `SuiServerRendererTest` green — it locks the SSR markup for every node.

## Modules

Libraries live under `core/`, `endpoint/`, `ext/`, `javafx/` and `stateful/`;
everything else is an application. A node type and the ability to render it belong together, so the
core owns only the types it can draw itself — anything needing its own painter
is an extension.

`javafx/` is its own folder because the desktop renderer is a third way of
drawing the same tree, not a part of the web one: it shares no code with
`core/`, only the model, and it drags in a per-platform toolkit that nothing
else wants. The artifactIds are unchanged — the coordinates on Maven Central do
not move with the directory.

- `core/mc-semantic-ui-core` — `UiNode` model + dual renderer (the heart)
- `endpoint/mc-semantic-ui-endpoint` — UI endpoints written once, with no web
  framework: `UiRoute`, `UiRequest`, `UiResponse`, `UiRouter` (request in,
  response out, no HTTP). One adapter module per host mounts the routes:
  `endpoint/mc-semantic-ui-endpoint-spring` (Spring MVC, as a `RouterFunction`)
  `endpoint/mc-semantic-ui-endpoint-jdk` (the JDK's `HttpServer`, for tests
  and demos) and `endpoint/mc-semantic-ui-endpoint-quarkus` (Quarkus, on its
  Vert.x Web router; the only module that knows Quarkus). `endpoint/mc-semantic-ui-endpoint-processor` is the annotation
  processor that writes `XRoutes` from an `@UiEndpoint` class; it knows the
  annotations by name only and must stay free of dependencies. The neutral
  module must stay free of Spring and the servlet API
- `javafx/mc-semantic-ui-javafx` — third renderer, a JavaFX desktop client;
  it paints the whole vocabulary bar one. `javafx/mc-semantic-ui-javafx-iframe`
  adds that one, `iframe`, alone: it needs `javafx-web`'s per-platform WebKit,
  and nothing else does
- `javafx/mc-semantic-ui-javafx-markdown`, `javafx/mc-semantic-ui-javafx-json` —
  JavaFX painters for the `markdown` and `json-viewer` extension types; each is
  its own module so an app pays only for what it shows
- `client/mc-sui-javafx-browser` — a browser for `UiNode` servers; knows no
  endpoints, just fetches a url and renders the tree. Handy for checking that
  a screen the SPA drives comes up the same on the desktop
- `ext/mc-semantic-ui-ext-json` (`json-viewer`),
  `ext/mc-semantic-ui-ext-markdown` (`markdown`),
  `ext/mc-semantic-ui-ext-diagram` (`diagram`),
  `ext/mc-semantic-ui-ext-chart` (`chart`),
  `ext/mc-semantic-ui-ext-kanban` (`kanban`, `kanban-lane`, `kanban-card`),
  `ext/mc-semantic-ui-ext-calendar` (`calendar`, `calendar-event`),
  `ext/mc-semantic-ui-ext-mindmap` (`mindmap`, `mindmap-node`) — each adds node types
- `stateful/mc-semantic-ui-stateful` — server-side stateful views: `SuiView<Model>`
  with Java listeners bound during `render(model)` (the model holds the data; children, their `Event<T>`
  wiring, topics and dialogs are declared in `render`; `openDialog`/`closeDialog` in listeners), a JSON-level `TreeDiff`
  that turns two renders into a `UiPatch`, a `ViewStateStore` SPI (in-memory
  and file stores shipped) and the one generic event endpoint, mounted on a `UiRouter` by
  `SuiViewEndpoint` (views registered with a factory, no scanning). Free of
  Spring and the servlet API like the endpoint module. Speaks the core protocol
  unchanged — never add client code or node types here; a programming model,
  not a node type, hence its own folder like `javafx/`.
  `stateful/mc-semantic-ui-stateful-postgres` adds a `ViewStateStore` in one
  PostgreSQL table over plain JDBC, for a cluster; the driver is the
  application's
- `stateful/mc-semantic-ui-stateful-validation` — Bean Validation
  (`jakarta.validation`) for the stateful forms and table rows, as a
  `FormValidator`; the only place jakarta may appear, the stateful module
  stays free of it
- `editor/mc-sui-editor` (+ `-app`, `-standalone-app`) — embeddable visual editor
- `demo/mc-sui-shop-spring-demo` (Postgres CRUD), `mc-sui-widget-demo`,
  `mc-sui-file-explorer-demo`, `mc-sui-shop-client-demo`,
  `mc-sui-quarkus-demo` (the endpoints on Quarkus, port 9096),
  `mc-sui-stateful-demo` (the product admin as stateful views on the JDK server, in-memory data,
  plus a supplier bean edited two-way with Bean Validation; view state in memory, files or PostgreSQL),
  `mc-sui-stateful-spring-demo` (skeleton: the stateful wiring under Spring Boot in one configuration class),
  `mc-sui-shop-node-demo` (no Java — `packaging: pom`, builds its npm side only)
- `website/` — Docusaurus docs (live in this repo; no separate deploy)

## Build & run

```bash
mvn clean install -DskipTests            # whole repo
mvn -pl core/mc-semantic-ui-core install      # one module, via the reactor root
mvn -pl core/mc-semantic-ui-core test -Dtest=SuiServerRendererTest

# apps
mvn -f editor/mc-sui-editor-app/pom.xml spring-boot:run   # http://localhost:8080/editor
mvn -f demo/mc-sui-shop-spring-demo/pom.xml    spring-boot:run   # needs Postgres; see its README

# docs
cd website && npm install && npm run start
```

The TS bundle is built by `frontend-maven-plugin`. Node installs **once** into a
shared `.node/` at the repo root. On a fresh build macOS can rarely fail the
first Node unpack (`Could not install Node: …/tmp`) — just re-run; Node is then
present and skipped. Prefer building single modules **via the reactor root**
(`-pl`) so the shared `.node` is reused (a bare `mvn -f <module>` reinstalls Node
under that module and can hit the same race).

## Parent / versioning

One parent for the whole repo: `parents/mc-semantic-ui-parent` (Java 21 +
Lombok + Spring Boot BOM + Jackson + frontend/handlebars). Every module inherits
it via `relativePath`. Libraries (`core`, `extensions`) stay Spring-free — the
BOM only manages versions; app modules add their own starters.

The whole repo shares one version (SemVer; pre-1.0 — breaking changes may land
in a minor); `main` always carries the next `-SNAPSHOT`. Every pom declares it
as `${revision}${sha1}${changelist}`; the parent pom defines `revision` and
`changelist` once, and `sha1` is a checkout's branch suffix
(`./after-branch-creation.sh`, so branches do not overwrite each other's
snapshot in `~/.m2`). Never write a literal version into a pom: the release
workflow sets the version in the parent pom alone (`./set-version.sh`), so a
module with a version of its own would be left behind. Released versions go to
Maven Central, see
[RELEASING.md](RELEASING.md).

## Conventions

- All Java packages use the `ai.mindconnect.*` root (e.g. `ai.mindconnect.ui.*`).
- SSR and SPA output must match; `encodeTrigger` + `data-trigger='…'` is the
  shared trigger encoding. Icons resolve via `renderIcon(name)` (lowercase-kebab
  sprite ids).
- **Stage only what you changed yourself.** Never `git add -A` or `git add .`
  — they sweep up whatever else happens to be in the working tree. Name the
  paths you touched. If something unrelated is lying around, leave it and say
  so; it is the author's to deal with, and a file nobody meant to commit is
  very hard to get back out of a shared history.
- **Git commits: do NOT add a `Co-Authored-By` trailer.**
- **Before committing a user-facing change, add a line to `CHANGELOG.md`**
  under `## [Unreleased]`. User-facing means someone depending on the library
  would want to know: a new node type, a changed behaviour, a fixed bug whose
  symptom they may have been living with. Refactorings, tests, docs and build
  plumbing do not need one — write the entry for a reader deciding whether to
  upgrade, not for the commit log, which the releases page already has.
  The release workflow renames `[Unreleased]` to the version being cut, so
  nothing is moved by hand; see [RELEASING.md](RELEASING.md).
