import type { UiTrigger, UiPage, UiPatch, UiToast, UiDialog } from "./model.js";
import type { SuiRenderer } from "./renderer.js";
import { applyMenuState, nextMenuState, restoreMenuState, wireRailFlyouts } from "./renderers/menu.js";
import { renderIcon } from "./renderers/icon.js";
import { wireOverflow } from "./renderers/overflow.js";
import { wireMenuButtons } from "./renderers/menu-button.js";
import { wireSuggest, setSuggestPicks } from "./renderers/suggest.js";
import { wireDrawers, type DrawerState } from "./renderers/drawer.js";
import { wireAutoScroll } from "./renderers/autoscroll.js";
import { wireRichText } from "./renderers/richtext.js";
import { snapTimeValue } from "./renderers/field.js";
import { t } from "./i18n.js";
import { seatAfterToggle } from "./renderers/choices.js";
import { withCsrf, type CsrfOptions } from "./csrf.js";
import { sanitizeRichText } from "./renderers/richtext.js";
import { buildSnapshot, type Snapshot, type SnapshotOptions, type SnapshotDom } from "./snapshot.js";

export { withCsrf, findCsrfToken, needsCsrfToken, type CsrfOptions, type CsrfToken } from "./csrf.js";
export {
    type Snapshot, type SnapshotOptions, type SnapshotMode, type SnapshotNode,
    type SnapshotField, type SnapshotAction, type SnapshotItem,
} from "./snapshot.js";

/**
 * Context handed to every {@link BehaviorHandler}. Captures the trigger
 * declaration, the JSON payload (collected from a {@code UiForm}-like node
 * if the trigger names one), the source DOM element, and the resolved
 * URL/method/fetcher the handler is expected to use.
 */
export interface BehaviorContext {
    trigger: UiTrigger;
    payload: Record<string, unknown> | null;
    sourceElement: HTMLElement;
    /** Resolved URL — the {@link UrlRewriter} has already been applied. */
    url: string;
    /** Resolved HTTP method, upper-cased. Defaults to {@code "GET"}. */
    method: string;
    /** The bus's configured fetcher (auth-aware via {@link SuiEventBus#setFetcher}). */
    fetch: typeof fetch;
    /** The owning bus, so handlers can {@link SuiEventBus#dispatch} follow-on triggers. */
    bus: SuiEventBus;
    /**
     * Files selected/dropped for an upload dispatch (a {@code UiUpload} drop
     * zone or a {@code FILE} field). Present for the {@code UPLOAD} behaviour
     * and for {@code INVOKE} handlers wired to an upload — a client handler can
     * read the raw {@code File} objects (e.g. to preview an image) with no
     * backend. {@code undefined} for ordinary triggers.
     */
    files?: File[];
}

/** Behaviour handlers implement what happens after the bus dispatches a trigger. */
export type BehaviorHandler = (ctx: BehaviorContext) => Promise<void> | void;

/**
 * A client-side handler invoked by the built-in {@code INVOKE} behaviour —
 * the browser-only counterpart to a server endpoint. It receives the same
 * {@link BehaviorContext} a server call would (trigger, collected payload,
 * source element, owning bus) and may return a {@link UiPage} or
 * {@link UiPatch}; the bus applies the result through its
 * {@link ResponseHandler}, exactly as if it had come back over the wire.
 *
 * <p>Returning {@code void}/{@code null}/{@code undefined} means "I already
 * applied whatever I needed to" (e.g. the handler called
 * {@code ctx.bus.applyPatch(...)} itself) — the bus does nothing further.
 * Handlers registered by name via {@link SuiEventBus#registerClientHandler}.
 */
export type ClientHandler =
    (ctx: BehaviorContext) => UiPage | UiPatch | void | Promise<UiPage | UiPatch | void>;

/** Hook for app-specific URL rewriting (UI path → API path). */
export type UrlRewriter = (uiUrl: string) => string;

/**
 * Hook for response bodies returned by the {@code APPLY_RESPONSE} behaviour
 * and by {@link SuiEventBus#navigate}. The default handler routes
 * {@link UiPatch} bodies through {@link SuiRenderer#applyPatch} and
 * {@link UiPage} bodies through {@link SuiEventBus#applyPage}; apps with a
 * custom response envelope replace it via {@link SuiEventBus#setResponseHandler}.
 */
export type ResponseHandler = (body: unknown, fallbackHref: string | undefined, bus: SuiEventBus) => Promise<void> | void;

/**
 * Hook for plain {@code [data-href]} clicks. Defaults to
 * {@link SuiEventBus#navigate}; apps that want different behaviour
 * (e.g. delegate to an external router) override via
 * {@link SuiEventBus#setOnNavigate}.
 */
export type NavigateHandler = (href: string) => Promise<void> | void;

/**
 * Hook for 401 responses observed during any built-in fetching. Wire it to
 * {@code redirectToLogin(...)} from {@link "./bff.js"} when running behind a
 * BFF. Return {@code true} (or a thenable thereof) to abort the caller;
 * the default {@code undefined} lets the response flow on.
 */
export type UnauthenticatedHandler =
    (response: Response, ctx: BehaviorContext | null) => Promise<boolean | void> | boolean | void;

/**
 * Classifies why a built-in fetch failed, so the {@link ErrorHandler} can
 * phrase the message accordingly.
 *
 * <ul>
 *   <li>{@code "network"} — the request never produced a response (backend
 *       down, DNS failure, CORS abort, offline). The browser rejects
 *       {@code fetch} with a {@code TypeError}; {@link #response} is
 *       {@code null}.</li>
 *   <li>{@code "http"} — a response came back but its status was not ok
 *       (4xx/5xx, excluding the 401 that the {@link UnauthenticatedHandler}
 *       already owns). {@link #response} is the failing {@link Response}.</li>
 * </ul>
 */
export interface SuiFetchError {
    kind: "network" | "http";
    /** The failing response for {@code "http"}; {@code null} for {@code "network"}. */
    response: Response | null;
    /** The thrown error for {@code "network"}; {@code null} for {@code "http"}. */
    cause: unknown;
    /** Resolved URL that was requested. */
    url: string;
    /** Behaviour context when the failure happened during a dispatch, else {@code null}. */
    ctx: BehaviorContext | null;
}

/**
 * Hook invoked whenever a built-in fetch fails — either the network never
 * produced a response or the response status was not ok. Defaults to
 * {@link SuiEventBus#showErrorToast}, which surfaces a red error toast
 * through the same toast container the server-driven toasts use. Apps that
 * want different UX (inline banner, retry button, telemetry) override via
 * {@link SuiEventBus#setOnError}.
 */
export type ErrorHandler = (error: SuiFetchError) => Promise<void> | void;

/**
 * Hook for individual SSE events arriving on a {@code STREAM} behaviour.
 *
 * <p>Handlers may inspect the live stream via {@code ctx.bus.activeStreams()}
 * to find the {@link StreamHandle} for the current channel. Returning
 * {@code "deferred"} signals the event could not be applied right now (e.g.
 * the target DOM is gone because the user navigated away) — the bus then
 * buffers the raw event and replays it once the page that owns the stream
 * is re-mounted.
 */
export type StreamEventHandler =
    (data: string, ctx: BehaviorContext) => Promise<void | "deferred"> | void | "deferred";

/**
 * A live SSE stream, registered with the bus's {@link StreamRegistry}. The
 * stream's lifecycle is decoupled from any single page render — once it
 * starts, it keeps reading even while the user navigates away, and any
 * events received while the owning page is detached are buffered on this
 * handle.
 *
 * <p>The {@link #returnHref} is the URL that, when navigated to, will
 * re-render the originating page. The status-toast uses it as the click
 * target so the user can jump back to the chat in one click.
 */
export interface StreamHandle {
    readonly channelId: string;
    readonly returnHref: string;
    readonly label: string;
    /** What the owning page calls itself; empty when it did not say. */
    readonly returnLabel: string;
    /**
     * {@code "idle"} = the connection is open but nothing is being produced
     * on it. A stream that outlives the work it carries — one opened per
     * SESSION rather than per unit of work — is open almost all the time, so
     * "a socket exists" stopped being a usable stand-in for "something is
     * running". Only a stream that has actually delivered an event since the
     * last {@code done} counts as running.
     */
    state: "idle" | "running" | "completed" | "errored";
    /**
     * Raw SSE event records waiting for their target: the current page does
     * not show this stream, or shows it but has not drawn the target yet.
     * Delivered in order as soon as it is there.
     */
    bufferedEvents: { event: string; data: string }[];
    /** {@code true} while the current page names this stream in {@code activeStreams}. */
    pageAttached: boolean;
    /**
     * Highest SSE id seen so far on this stream. Tracked so a reconnect
     * (after F5 / tab close) can pass it as {@code lastSeq} and the server
     * replays only the events that arrived in between. 0 = no events seen.
     */
    lastSeq: number;
    /**
     * When anything last arrived on this stream ({@code Date.now()}),
     * heartbeat comments included. An open stream that stays silent for
     * longer than the bus's stale limit is taken for dead and marked
     * {@code errored}; see {@link SuiEventBus#setStreamStaleAfter}.
     */
    lastActivityAt: number;
    /** Cancels the underlying fetch reader. */
    abort: () => void;
}

/**
 * Notified whenever the stream registry changes — a stream opened, closed,
 * changed state, or had its page mounted/unmounted.
 *
 * <p>The framework does not render stream status itself. What "an agent is
 * running" should look like — a toast, a badge, a spinner in a header, or
 * nothing at all — is an application decision, and so is the wording: this
 * layer moves bytes and cannot know whether it is carrying a chat, a report
 * or an import.
 */
export type StreamStateListener = (streams: readonly StreamHandle[]) => void;

/**
 * Loading-indicator policy. {@code "auto"} (default) wraps every dispatch
 * in {@code renderer.showLoading()/hideLoading()}; {@code "manual"} leaves
 * it to the handler; a function lets the app filter per-behaviour.
 */
export type LoadingPolicy = "auto" | "manual" | ((ctx: BehaviorContext) => boolean);

/**
 * Centralised event handling, behaviour dispatch and SPA navigation for
 * one semantic-ui root element. Owns one {@code click} and one
 * {@code submit} listener at the root, plus built-in behaviours for the
 * four canonical {@link UiTrigger.Behavior} values (APPLY_RESPONSE,
 * STREAM, DOWNLOAD, OPEN_IN_TAB), and an in-memory router that handles
 * {@code [data-href]} clicks, {@code popstate} and the {@code UiPage} →
 * {@code pushState} flow.
 *
 * <h2>Built-in interactions (no app code required)</h2>
 * <ul>
 *   <li>Click on {@code [data-trigger]} / {@code [data-action]} →
 *       dispatched through the matching behaviour.</li>
 *   <li>Click on {@code [data-href]} without a trigger → routed through
 *       {@link #navigate}, with the link marked busy ({@code .is-loading})
 *       until the page has arrived.</li>
 *   <li>Click on {@code .sui-tab} → either client-side panel switch
 *       (no {@code data-href}/{@code href}) or SPA navigation when the
 *       tab is rendered as an {@code <a>} with a navigation target
 *       (the SSR-friendly tab variant).</li>
 *   <li>{@code submit} on a form rendered with {@code data-sui="form"} →
 *       dispatches the form's first action trigger.</li>
 *   <li>Buttons with {@code data-confirm} prompt before firing.</li>
 *   <li>{@code APPLY_RESPONSE} fetches JSON, hands the body to the
 *       configured {@link ResponseHandler} (default: branch between
 *       {@code UiPage} and {@code UiPatch}).</li>
 *   <li>{@code DOWNLOAD} fetches a blob and triggers the browser save
 *       dialog, picking the filename from {@code Content-Disposition}.</li>
 *   <li>{@code OPEN_IN_TAB} fetches a blob and opens it in a new tab.</li>
 *   <li>{@code STREAM} POSTs and parses an SSE response; each
 *       {@code event:patch} block is fed into
 *       {@link SuiRenderer#applyPatch}. App-defined event names go through
 *       the {@link StreamEventHandler} map.</li>
 *   <li>401 responses go through the {@link UnauthenticatedHandler}.</li>
 *   <li>Every dispatch is wrapped in
 *       {@code renderer.showLoading()/hideLoading()} unless the policy is
 *       overridden via {@link #setLoadingPolicy}.</li>
 *   <li>{@code navigate(href)} fetches and applies a {@code UiPage};
 *       {@code popstate} re-navigates to the current path. History
 *       updates can be turned off via {@link #setHistoryEnabled}.</li>
 * </ul>
 */
/**
 * What {@link SuiEventBus#perform} is asked to do: fill some fields in, then
 * press something. Both halves are optional — fields alone type without
 * pressing, an action alone presses without typing.
 */
export interface PerformCommand {
    /** Field id → the value to put in, as a user typing would. */
    fields?: Record<string, unknown>;
    /** The id of what to press: an action, a menu entry, a clickable row. */
    action?: string;
    /**
     * Answers the action's {@code confirm} question with yes. Without it an
     * action that asks still asks, in the browser, exactly as a click does —
     * the bus is not in a position to know whether the user agreed somewhere
     * else, so it does not guess.
     */
    confirmed?: boolean;
}

/** Why a {@link PerformCommand} did not fire. */
export type PerformFailure =
    /** No field with that id on the screen. */
    | "unknown-field"
    /** No action with that id on the screen. */
    | "unknown-action"
    /** The control is on the screen but disabled. */
    | "disabled"
    /** The control is there and enabled, but nothing is wired to it. */
    | "no-trigger"
    /** The action asked, and the answer was no. */
    | "cancelled";

/** What {@link SuiEventBus#perform} answers. */
export interface PerformResult {
    /** True when everything asked for happened. */
    ok: boolean;
    /** True when the action fired. False for a fields-only command, and for every failure. */
    triggered: boolean;
    /** Which bus answered. */
    busId: string;
    /** The action that was asked for, when one was. */
    action?: string;
    /** The fields that were filled in, in the order they were given. */
    fields?: string[];
    reason?: PerformFailure;
    /** A sentence a human (or an agent) can read. */
    message?: string;
}

export class SuiEventBus {

    private readonly renderer: SuiRenderer;
    private readonly root: HTMLElement;
    private readonly behaviors = new Map<string, BehaviorHandler>();
    /** Named client-side handlers dispatched by the built-in {@code INVOKE} behaviour. */
    private readonly clientHandlers = new Map<string, ClientHandler>();
    private readonly streamEventHandlers = new Map<string, StreamEventHandler>();
    /**
     * Live SSE streams that survive navigation. Keyed by channel id (taken
     * from the {@code Sui-Stream-Channel} response header, falling back to a
     * synthetic uuid). See {@link StreamHandle} for the lifecycle contract.
     */
    private readonly streams = new Map<string, StreamHandle>();
    /** DOM id of the toast element that shows the "Agent running…" indicator. */
    /** How long a finished stream stays listed before it is dropped. */
    private static readonly STREAM_REAP_DELAY_MS = 5000;
    /** How often the watchdog looks for streams that went silent. */
    private static readonly STREAM_WATCHDOG_INTERVAL_MS = 10_000;
    /** Silence after which an open stream counts as lost; 0 = never. */
    private streamStaleAfterMs = 60_000;
    private streamWatchdog: ReturnType<typeof setInterval> | null = null;
    private lastWatchdogTick = 0;
    private watchdogGraceUntil = 0;

    private readonly streamStateListeners: StreamStateListener[] = [];
    /** Pending removals of finished streams, keyed by channel. */
    private readonly streamReapers = new Map<string, ReturnType<typeof setTimeout>>();
    /** Streams whose buffer is being handed over right now, so two flushes cannot interleave. */
    private readonly flushing = new Set<StreamHandle>();
    private rewriter: UrlRewriter = (u) => u;
    private responseHandler: ResponseHandler = defaultResponseHandler;
    private navigateHandler: NavigateHandler | null = null;
    private unauthenticatedHandler: UnauthenticatedHandler | null = null;
    private errorHandler: ErrorHandler = (e) => this.showErrorToast(e);
    /** What {@link #setFetcher} was given; {@link #fetcher} is it with the CSRF token added. */
    private rawFetcher: typeof fetch = (input, init) => fetch(input, init);
    private csrfOptions: CsrfOptions | false = {};
    private fetcher: typeof fetch = withCsrf(this.rawFetcher, this.csrfOptions);
    private loadingPolicy: LoadingPolicy = "auto";
    /** The current page's {@link UiPage#requestHeaders}, as the latest answers left them; null when it has none. */
    private requestHeaders: Record<string, string> | null = null;
    /** The current page's {@link UiPage#sequentialTriggers}. */
    private sequentialTriggers = false;
    /** Where triggers wait for the one before them while the page is sequential or carries request headers. */
    private triggerQueue: Promise<void> = Promise.resolve();
    /**
     * The fetcher behaviours get: {@link #fetcher} plus the page's request
     * headers on requests to this origin, whose answers may replace them.
     */
    private readonly triggerFetch: typeof fetch = async (input, init) => {
        const carried = this.requestHeaders;
        if (!carried || !isSameOrigin(input)) return this.fetcher(input, init);
        const headers = new Headers(init?.headers);
        for (const [name, value] of Object.entries(carried)) headers.set(name, value);
        const res = await this.fetcher(input, { ...init, headers });
        // Only into the set the request went out with: a new page may have replaced it meanwhile.
        if (this.requestHeaders === carried) {
            for (const name of Object.keys(carried)) {
                const answered = res.headers?.get?.(name);
                if (answered != null) carried[name] = answered;
            }
        }
        return res;
    };
    /** How this bus names itself; see {@link #id}. */
    private myId: string;
    private historyEnabled = true;
    private popstateInstalled = false;
    /** Pre-bound {@link #navigate} so callers can pass it as a function. */
    readonly navigate: (href: string) => Promise<void>;

    constructor(renderer: SuiRenderer, root: HTMLElement) {
        this.renderer = renderer;
        this.root = root;
        this.navigate = this.doNavigate.bind(this);
        this.installRootListeners();
        this.ensureDialogHost();
        this.registerDefaultBehaviors();
        this.seedModelsFromDocument();
        this.seedRequestHeadersFromDocument();
        this.seedActiveStreamsFromDocument();
        // A MERGE re-renders its target from the model; this is how it learns
        // what the user has entered since, so the re-render keeps it. Optional
        // call: a bus may be handed a renderer stand-in without the method.
        this.renderer.setInputReader?.(harvestNamedControls);
        this.installAutoEnhance();
        // Marks what this bus drives, for controls that do nothing without it —
        // an orderable group's move buttons stay hidden on a page rendered
        // without a bus. On the root (and the dialog host, below), not <html>:
        // exactly the elements inScope() accepts, and out of reach of theme
        // switchers that overwrite the document's class attribute.
        root.setAttribute?.("data-sui-live", "");
        // A page may carry two buses (an app and an embedded widget). Both
        // answer a snapshot, so both have to be addressable — by the root's
        // own id where it has one, otherwise by a number.
        this.myId = root.id || `sui-bus-${++busCounter}`;
        root.setAttribute?.("data-sui-bus", this.myId);
        liveBuses.set(this.myId, this);
        // A patch SSE event is so universal that we wire it as a built-in
        // stream handler; apps can override by registering another handler
        // under the same name.
        this.onStreamEvent("patch", (data) => {
            try { this.renderer.applyPatch(JSON.parse(data)); }
            catch (err) { console.error("SuiEventBus: patch parse error", err, data); }
        });
        // A trigger event is the server asking the page to fire a trigger, as
        // a click would: through dispatch, so the page's request headers, its
        // trigger queue and the answer's handling all apply. Awaited, so the
        // triggers of one stream go out one after the other.
        this.onStreamEvent(TRIGGER_EVENT, async (data) => {
            let trigger: UiTrigger;
            try { trigger = JSON.parse(data); }
            catch (err) { console.error("SuiEventBus: trigger parse error", err, data); return; }
            await this.dispatch(trigger);
        });
    }

    // ── Configuration ─────────────────────────────────────────────────────

    /** Registers (or replaces) a behaviour handler. */
    registerBehavior(name: string, handler: BehaviorHandler): this {
        this.behaviors.set(name, handler);
        return this;
    }

    /**
     * Registers (or replaces) a client-side handler for the built-in
     * {@code INVOKE} behaviour. A trigger with
     * {@code behavior: "INVOKE", handler: "<name>"} calls the function
     * registered here under {@code name} instead of fetching a URL — the
     * handler is a browser-local "endpoint". See {@link ClientHandler}.
     */
    registerClientHandler(name: string, handler: ClientHandler): this {
        this.clientHandlers.set(name, handler);
        return this;
    }

    /** Registers (or replaces) a stream-event handler used by the {@code STREAM} behaviour. */
    onStreamEvent(name: string, handler: StreamEventHandler): this {
        this.streamEventHandlers.set(name, handler);
        return this;
    }

    /**
     * Registers a listener for stream-registry changes, so the application
     * can render whatever status surface it wants. Called immediately with
     * the current state, so a listener registered after streams already
     * exist does not start out blind.
     *
     * <p>Listen for state, not for events: a stream also changes what it
     * means when its page is mounted or unmounted, which no SSE event
     * announces.
     */
    onStreamStateChange(listener: StreamStateListener): this {
        this.streamStateListeners.push(listener);
        try {
            listener(this.streamSnapshot());
        } catch (err) {
            console.error("SuiEventBus: stream-state listener failed", err);
        }
        return this;
    }

    /**
     * Replaces the fetcher used by every built-in behaviour and by {@link #navigate}.
     * Whatever it is, unsafe same-origin requests still get the page's CSRF token
     * (see {@link #setCsrf}); a fetcher that sets the header itself is left alone.
     */
    setFetcher(fetcher: typeof fetch): this {
        this.rawFetcher = fetcher;
        this.fetcher = withCsrf(fetcher, this.csrfOptions);
        return this;
    }

    /**
     * How the CSRF token is found. By default the bus sends it on every POST, PUT,
     * PATCH and DELETE to this origin when the page carries one — the
     * {@code _csrf} / {@code _csrf_header} meta tags, or else the
     * {@code XSRF-TOKEN} cookie as {@code X-XSRF-TOKEN} — and sends nothing when
     * it carries none. Rename the cookie or header here, or pass {@code false} to
     * turn it off.
     */
    setCsrf(options: CsrfOptions | false): this {
        this.csrfOptions = options;
        this.fetcher = withCsrf(this.rawFetcher, options);
        return this;
    }

    /** Installs the URL-rewriting hook (UI path → API path). */
    setUrlRewriter(rewriter: UrlRewriter): this {
        this.rewriter = rewriter;
        return this;
    }

    /**
     * Replaces the response handler used by {@code APPLY_RESPONSE} and by
     * {@link #navigate}. The default branches between {@code UiPage} (full
     * swap + {@code pushState}) and {@code UiPatch} (in-place via
     * {@link SuiRenderer#applyPatch}); apps with a custom envelope override
     * to unwrap their own shape first.
     */
    setResponseHandler(handler: ResponseHandler): this {
        this.responseHandler = handler;
        return this;
    }

    /**
     * Replaces the navigation handler invoked for plain {@code [data-href]}
     * clicks. The default is {@link #navigate} (built-in router); apps
     * that route through an external SPA library override here.
     */
    setOnNavigate(handler: NavigateHandler): this {
        this.navigateHandler = handler;
        return this;
    }

    /** Installs the 401 handler invoked by every built-in fetching path. */
    setOnUnauthenticated(handler: UnauthenticatedHandler): this {
        this.unauthenticatedHandler = handler;
        return this;
    }

    /**
     * Replaces the handler invoked when a built-in fetch fails (network down
     * or non-ok HTTP status). The default shows a red error toast; override
     * to integrate an inline banner, retry affordance, or error telemetry.
     */
    setOnError(handler: ErrorHandler): this {
        this.errorHandler = handler;
        return this;
    }

    /**
     * Turns the built-in {@code history.pushState} updates and the
     * {@code popstate} listener on or off. Off is useful for embedded
     * widgets that mustn't touch the host page's address bar.
     */
    setHistoryEnabled(enabled: boolean): this {
        this.historyEnabled = enabled;
        if (enabled) this.installPopstateListener();
        return this;
    }

    /**
     * Picks whether the renderer's loading indicator is shown around each
     * dispatch.
     */
    setLoadingPolicy(policy: LoadingPolicy): this {
        this.loadingPolicy = policy;
        return this;
    }

    /**
     * How long an open stream may stay silent — no event, no heartbeat
     * comment — before the bus takes it for dead: it closes the connection,
     * marks the stream {@code errored} and tells the stream-state listeners.
     * A connection that hangs without ending (a phone that locked its screen,
     * a proxy that dropped the socket) otherwise leaves the page deaf without
     * anyone noticing. Default 60 s, comfortably above a server heartbeat of
     * 20–30 s; {@code 0} switches the check off.
     */
    setStreamStaleAfter(ms: number): this {
        this.streamStaleAfterMs = Math.max(0, ms);
        this.updateStreamWatchdog();
        return this;
    }

    // ── Reading the screen, and acting on it ──────────────────────────────

    /**
     * What this bus calls itself — the root element's id when it has one,
     * otherwise {@code sui-bus-N}. Also written on the root as
     * {@code data-sui-bus}, so a page with two buses can tell which one
     * answered. See {@link suiBus} to find a bus by that name.
     */
    id(): string {
        return this.myId;
    }

    /** Renames the bus. The root's {@code data-sui-bus} follows. */
    setId(id: string): this {
        liveBuses.delete(this.myId);
        this.myId = id;
        this.root.setAttribute?.("data-sui-bus", id);
        liveBuses.set(id, this);
        return this;
    }

    /**
     * What is on the screen right now, as data — the tree the renderer drew,
     * with every value read back out of the DOM.
     *
     * <p>Two shapes: {@code "outline"} (the default) lists only what someone
     * acting on this screen needs — titles, rows, fields with their current
     * values, and what can be pressed; {@code "full"} returns the nodes as
     * they were rendered, for debugging. {@code root} narrows it to one
     * subtree, {@code depth} and {@code maxChars} keep a large screen from
     * producing a large answer — whatever they cut is marked
     * {@code truncated}.
     *
     * <p>Secrets are left out of both shapes: a password or file field, and
     * any field whose name reads like a token, says {@code omitted: true}
     * instead of a value.
     */
    snapshot(options: SnapshotOptions = {}): Snapshot {
        const dom: SnapshotDom = {
            // Inside this bus only, as perform is: were two buses to render
            // the same id, the document would answer with whichever came
            // first and this bus would describe the other one's screen.
            byId: (id) => {
                const el = document.getElementById(id);
                return el && this.inScope(el) ? el : null;
            },
            values: (element) => harvestNamedControls(element),
        };
        return buildSnapshot(this.renderer.tree?.() ?? null, options, {
            dom,
            busId: this.myId,
            // Each node type describes itself; the renderer holds the register.
            outlineFor: (type) => this.renderer.outlineFor?.(type),
            resolveRoot: (id) => this.renderer.nodeById?.(id) as Record<string, unknown> | undefined,
        });
    }

    /**
     * Does from the outside what a click does: fills the named fields in (as
     * typing does, {@code input} and {@code change} events included, so a
     * rich-text editor and an {@code onChange} trigger both notice), then
     * fires the action — through the very same path a real click takes, so
     * the request, the busy state, the patch and the toast are the same.
     *
     * <p>An action that asks a question still asks it, unless the command
     * says {@code confirmed: true} — the agreement was obtained somewhere
     * else and the bus is told so rather than guessing.
     *
     * <p>Nothing is fired unless everything asked for is there: an unknown
     * field, an unknown or disabled action, or an action with nothing wired
     * to it comes back as a reason, having changed nothing that was not
     * asked for.
     */
    async perform(command: PerformCommand): Promise<PerformResult> {
        const fields: string[] = [];
        for (const [id, value] of Object.entries(command.fields ?? {})) {
            if (!this.setFieldValue(id, value)) {
                return this.performFailed("unknown-field", `no field "${id}" on this screen`, command.action, fields);
            }
            fields.push(id);
        }
        if (!command.action) return { ok: true, triggered: false, busId: this.myId, fields };

        const el = this.performTarget(command.action);
        if (!el) {
            return this.performFailed("unknown-action", `no action "${command.action}" on this screen`, command.action, fields);
        }
        // `.is-loading` is a guard too: a busy control is unclickable by CSS
        // alone (pointer-events: none) and has no disabled attribute when it
        // is a link. The snapshot already reports it as not enabled; firing it
        // from here would re-send what the server is still working on.
        const busy = el.classList?.contains?.("is-loading") === true;
        if (busy || el.hasAttribute("disabled") || el.getAttribute("aria-disabled") === "true") {
            const why = busy
                ? "it is busy"
                : el.dataset.disabledReason || el.getAttribute("title") || "it is disabled";
            return this.performFailed("disabled", `"${command.action}" cannot be used right now: ${why}`, command.action, fields);
        }
        const question = el.dataset.confirm;
        if (question && !command.confirmed && !window.confirm(question)) {
            return this.performFailed("cancelled", question, command.action, fields);
        }
        const trigger = this.parseTrigger(el) ?? this.ssrFormTrigger(el) ?? this.parseTriggerAttr(el, "data-sui-on-click");
        if (!trigger) {
            if (el.dataset.href) {
                await this.navigateFrom(el, el.dataset.href);
                return { ok: true, triggered: true, busId: this.myId, action: command.action, fields };
            }
            return this.performFailed("no-trigger", `"${command.action}" has nothing wired to it`, command.action, fields);
        }
        // Exactly what the click path infers, and only there: a button sends
        // its form, and so does an entry of a menu standing in a button bar.
        if (el.hasAttribute("data-action") || el.closest(".sui-form-footer .sui-menu-button--action")) {
            this.inferImplicitPayload(trigger, el);
        }
        await this.dispatch(trigger, el);
        return { ok: true, triggered: true, busId: this.myId, action: command.action, fields };
    }

    private performFailed(reason: PerformFailure, message: string, action: string | undefined, fields: string[]): PerformResult {
        return { ok: false, triggered: false, busId: this.myId, action, fields, reason, message };
    }

    /**
     * The element an action id names. An action, a menu entry and a node with
     * an {@code onClick} all carry their id themselves; a clickable list row
     * carries it on the {@code <li>} while the trigger sits on the row's
     * label, which is the one indirection this has to know about.
     */
    private performTarget(id: string): HTMLElement | null {
        const byId = document.getElementById(id);
        // Only what this bus drives: its own root and the dialogs above it,
        // the same test a click has to pass. A page may carry two buses, and
        // the other one's buttons are not this one's to press.
        const el = byId && this.inScope(byId) ? byId : null;
        if (el && (el.hasAttribute("data-trigger") || el.hasAttribute("data-sui-on-click") || el.hasAttribute("data-href") || el.hasAttribute("data-action"))) {
            return el;
        }
        const label = el?.querySelector<HTMLElement>(".sui-list-item-label[data-trigger]");
        if (label) return label;
        return this.queryInScope(`[data-action="${cssEscape(id)}"]`) ?? el;
    }

    /** The first element matching {@code selector} inside what this bus drives. */
    private queryInScope(selector: string): HTMLElement | null {
        return this.root.querySelector?.<HTMLElement>(selector)
            ?? this.dialogListenerHost?.querySelector?.<HTMLElement>(selector)
            ?? null;
    }

    /**
     * Puts a value into a field as typing would: the control gets it, and
     * {@code input} plus {@code change} go out so everything listening — the
     * rich-text editor's hidden input, a field's {@code onChange} trigger, a
     * form that submits on change — sees what a user would have caused.
     *
     * @return false when the screen has no such field, which stops
     *         {@link #perform} before it fires anything
     */
    private setFieldValue(id: string, value: unknown): boolean {
        const el = document.getElementById(id);
        // A field on another bus's screen is not this bus's to fill in.
        if (!el || !this.inScope(el)) return false;
        // Rich text: the editable area is the field, and the hidden input the
        // form reads is filled by the editor's own input listener.
        const editor = el.classList?.contains("sui-richtext-editor")
            ? el
            : el.querySelector?.<HTMLElement>(".sui-richtext-editor");
        if (editor) {
            editor.innerHTML = sanitizeRichText(value == null ? "" : String(value));
            this.fireOn(editor, "input");
            this.fireOn(editor, "change");
            return true;
        }
        // A SELECT or MULTISELECT with suggestions: the picks are chips or a
        // hidden input behind a search box, and the search box speaks for them.
        const picked = setSuggestPicks(el, value);
        if (picked !== undefined) {
            if (picked) { this.fireOn(picked, "input"); this.fireOn(picked, "change"); }
            return true;
        }
        const controls = this.controlsNamed(el, id);
        if (controls.length === 0) return false;
        // Only what actually moved reports itself, and only the way a browser
        // would: a radio that lost the dot stays silent, the one that gained
        // it speaks. Firing on every control of a group made a field's
        // onChange run once per option, and a field set to the value it
        // already had submitted a form nobody had touched.
        const moved: Array<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement> = [];
        for (const control of controls) {
            const before = controlState(control);
            writeControl(control, value);
            if (controlState(control) !== before && speaks(control)) moved.push(control);
        }
        for (const control of moved) {
            this.fireOn(control, "input");
            this.fireOn(control, "change");
        }
        return true;
    }

    /** The controls a field id submits under — the element itself, or the named ones inside it. */
    private controlsNamed(el: HTMLElement, id: string): Array<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement> {
        const named = (c: Element): c is HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement =>
            (c as { name?: string }).name === id;
        if (named(el)) return [el];
        const inside = el.querySelectorAll?.<HTMLElement>("input[name], select[name], textarea[name]") ?? [];
        return Array.from(inside).filter(named);
    }

    /** Sends a DOM event from an element, where the environment has them. */
    private fireOn(el: HTMLElement, type: string): void {
        try {
            if (typeof Event !== "function" || typeof el.dispatchEvent !== "function") return;
            el.dispatchEvent(new Event(type, { bubbles: true }));
        } catch (err) {
            console.warn("SuiEventBus: could not fire", type, err);
        }
    }

    // ── Navigation (built-in router) ──────────────────────────────────────

    /**
     * Fetches {@code href} (after URL-rewriting) and applies the response
     * via {@link ResponseHandler}. Pushes {@code href} into the address bar
     * when history is enabled and the response was a {@link UiPage}.
     *
     * <p>The method is also exposed as the bound property
     * {@link #navigate} so callers can pass it as a function reference
     * without losing {@code this}.
     */
    private async doNavigate(href: string): Promise<void> {
        // Delegate to the app's external navigate handler if one is set —
        // typical for apps that integrate an external SPA router.
        if (this.navigateHandler) {
            await this.navigateHandler(href);
            return;
        }
        const url = this.rewriter(href);
        const res = await this.safeFetch(url, undefined, null);
        if (!res) return; // network failure already reported
        if (await this.handleUnauthenticated(res, null)) return;
        if (await this.reportHttpError(res, url, null)) return;
        const ct = res.headers.get("content-type") ?? "";
        const body = (res.status !== 204 && ct.includes("application/json"))
            ? await res.json()
            : null;
        await this.responseHandler(body, href, this);
    }

    /**
     * Applies a {@link UiPage} to the root and pushes {@code page.navigate}
     * (or {@code fallbackHref}) into the address bar when history is on.
     * Called by the default {@link ResponseHandler}; apps with custom
     * routing can call this directly after unwrapping their envelope.
     */
    applyPage(page: UiPage | null | undefined, fallbackHref?: string): void {
        if (page && page.node) this.renderer.mount(page.node);
        // A new page brings its own request headers, or none.
        this.requestHeaders = nonEmptyHeaders(page?.requestHeaders);
        this.sequentialTriggers = page?.sequentialTriggers === true;
        // A full page render is a fresh screen: drop the previous page's open
        // dialogs and paint this page's own (page.dialogs) into the host. Each
        // dialog is a UiDialog node (a fixed-position .sui-dialog-host overlay
        // carrying its own id); later opens/closes are APPEND/REMOVE patches.
        this.renderDialogs(page?.dialogs);
        if (page?.toasts) showToasts(page.toasts);
        // The page says which streams it shows: activeStreams. That list,
        // not the DOM, decides what stays attached — the DOM is not the new
        // page yet when this runs under a view transition. A stream the
        // page names is attached (buffered events replay into it) or gets
        // opened; one it does not name has left the screen.
        const shown = page?.activeStreams ?? [];
        this.reconcileStreamAttachments(shown);
        this.reconnectMissingStreams(shown);
        if (!this.historyEnabled) return;
        const dest = page?.navigate ?? fallbackHref;
        if (dest) window.history.pushState({}, "", dest);
    }

    /**
     * For every server-listed active stream whose channelId we don't already
     * have a live {@link StreamHandle} for, open a GET to the server's resume
     * URL and feed the resulting SSE stream through the same
     * {@link #consumeSse} path as a fresh POST stream. {@code lastSeq} is the
     * last event id a finished handle for the channel saw, otherwise the value
     * the resume URL came with, otherwise 0 — the server replays whatever it
     * still has in its ring buffer after it.
     *
     * <p>A handle that has reached {@code completed} or {@code errored} does
     * not count as "already have": its connection is over, and it only sits in
     * the registry for the reap grace period. The page has just said the
     * stream is live, and the page is the authority — so the dead handle is
     * discarded and the stream reopened. Skipping it, as this method used to,
     * left a tab deaf whenever its server came back inside that grace period:
     * the page was re-fetched, the reconnect was declined, and five seconds
     * later the reaper removed the only handle without replacing it.
     *
     * <p>Quiet failure model: if a resume URL 404s (stream finished between
     * page-render and client-applyPage), we just log and move on. The next
     * applyPage will see no entry for that channel and the UI converges.
     */
    private reconnectMissingStreams(entries: NonNullable<UiPage["activeStreams"]>): void {
        for (const entry of entries) {
            if (!entry?.channelId || !entry.resumeUrl) continue;
            const existing = this.streams.get(entry.channelId);
            let lastSeq = 0;
            if (existing) {
                if (existing.state !== "completed" && existing.state !== "errored") continue;
                lastSeq = existing.lastSeq;
                this.discardStream(existing);
            }
            void this.openReconnectStream(entry, lastSeq).catch(err => {
                console.warn(`SuiEventBus: reconnect ${entry.channelId} failed`, err);
            });
        }
    }

    /**
     * GET-side counterpart to {@link #streamBehavior}. Same lifecycle (handle
     * in the registry, pageAttached reconcile, dispatchStreamEvent) but
     * issues a GET carrying exactly one {@code lastSeq} instead of a POST with
     * a payload: the given last event id when there is one, otherwise the one
     * the resume URL came with.
     */
    private async openReconnectStream(entry: NonNullable<UiPage["activeStreams"]>[number],
                                      knownLastSeq: number): Promise<void> {
        const url = withLastSeq(entry.resumeUrl, knownLastSeq);
        const abortController = new AbortController();
        const handle: StreamHandle = {
            channelId: entry.channelId,
            returnHref: entry.returnHref ?? (window.location.pathname + window.location.search),
            label: entry.label ?? "Agent",
            returnLabel: entry.returnLabel ?? "",
            // Idle until proven otherwise: this stream was opened because the
            // page named it, not because work was submitted. The first event
            // promotes it. A POST stream (see streamBehavior) still starts as
            // "running" — there the request itself IS the work.
            state: "idle",
            bufferedEvents: [],
            pageAttached: true,          // opened because the page named it
            lastSeq: url.lastSeq,
            lastActivityAt: Date.now(),
            abort: () => abortController.abort(),
        };
        // Registered before the request goes out, not once the response is
        // in. A quiet session stream writes nothing until its first
        // heartbeat, so the response headers can take seconds to arrive, and
        // an applyPage in that window would open a second connection to the
        // same channel — one of which nobody would ever close.
        this.streams.set(entry.channelId, handle);
        this.notifyStreamState();

        let res: Response;
        try {
            res = await this.fetcher(url.href, {
                method: "GET",
                headers: { "Accept": "text/event-stream" },
                signal: abortController.signal,
            });
        } catch (err) {
            // Reported, not dropped: the page names this stream and now has
            // none. The reaper clears the slot; the next applyPage reopens it.
            this.loseStream(handle);
            if (isAbort(err)) return;   // closed on purpose, or by the watchdog
            throw err;
        }
        if (!res.ok || !res.body) {
            console.warn(`SuiEventBus: reconnect ${entry.channelId} got`, res.status);
            this.loseStream(handle);
            return;
        }

        // Reuse the regular streaming loop. A synthetic BehaviorContext is
        // enough — the patch handler only reads {bus} from closure.
        const ctx: BehaviorContext = this.syntheticReplayContext(handle);
        void this.consumeSse(res.body, ctx, handle).catch(err => {
            if (isAbort(err)) return;   // closed on purpose: nothing went wrong
            console.warn(`SuiEventBus: reconnect ${entry.channelId} aborted`, err);
            handle.state = "errored";
            this.notifyStreamState();
        });
    }

    /**
     * Public view of all currently registered streams. Handlers and apps
     * can use this to surface "agent X is still running" UI outside the
     * stream's originating page.
     */
    activeStreams(): readonly StreamHandle[] {
        return Array.from(this.streams.values());
    }

    /**
     * Walks every registered stream and re-evaluates its {@code pageAttached}
     * flag against the page that was just applied: attached means the page
     * names the stream in {@code activeStreams}. When a stream that was
     * detached comes back (the user navigated back to the chat), all events
     * buffered while detached are replayed through their registered
     * handlers — then the buffer is cleared.
     *
     * <p>The page's list is the authority, not the DOM. The bus used to look
     * for the stream's target element instead, and that is wrong at exactly
     * this moment: under a view transition the renderer swaps the DOM a
     * frame after {@code mount()} returns, so the element found belonged to
     * the page on its way out, and every navigation kept the wrong stream.
     *
     * <p>A stream the page does not name is closed, running or not. A page
     * that shows it again names it, which reopens it, and the server's
     * replay brings what was missed — that is what the resume URL is for.
     * Keeping the connection open instead, as this method used to, cost one
     * per page ever visited in the tab (a browser grants six per host), and
     * for a running stream it also meant buffering every token of an answer
     * nobody was looking at, to replay it into a page the server had already
     * rendered complete. Whether work finished while the user was away is
     * the application's to tell, over a channel it holds anyway.
     */
    private reconcileStreamAttachments(shown: NonNullable<UiPage["activeStreams"]>): void {
        const named = new Set(shown.map(entry => entry?.channelId));
        for (const stream of Array.from(this.streams.values())) {
            const wasAttached = stream.pageAttached;
            const nowAttached = named.has(stream.channelId);
            stream.pageAttached = nowAttached;
            if (!nowAttached) {
                this.discardStream(stream);
                continue;
            }
            if (!wasAttached && nowAttached) void this.flushBuffered(stream);
        }
        this.notifyStreamState();
    }

    /**
     * Whether an event for this stream can land right now: the element the
     * events go into is drawn. A DOM look-up on purpose, and deliberately
     * not the page's list — that list says which streams to keep open, this
     * says where an event can go, and the two differ at the edges: under a
     * view transition the page is applied a frame after it is announced, so
     * an event in that frame has nowhere to go yet; and a stream a POST
     * started, which no page lists, still lands in its target whenever that
     * target is on screen.
     */
    private canReceive(handle: StreamHandle, eventName: string): boolean {
        // A trigger and the done after it land in no element: they are the bus's own business.
        // Kept waiting for a target a push channel never has, a done would hold up every event after it.
        if (eventName === TRIGGER_EVENT || eventName === "done") return true;
        return this.findStreamTarget(handle.channelId) != null;
    }

    /**
     * Hands a stream's waiting events over, oldest first, stopping at the
     * first one the page cannot take yet (it stays at the head, order kept).
     * Runs when the page names the stream again and whenever the DOM has
     * changed (see {@link #enhance}), so an event that waited for its target
     * lands as soon as the target is drawn.
     */
    private async flushBuffered(handle: StreamHandle): Promise<void> {
        if (this.flushing.has(handle)) return;
        this.flushing.add(handle);
        try {
            while (handle.bufferedEvents.length > 0 && this.canReceive(handle, handle.bufferedEvents[0].event)) {
                const next = handle.bufferedEvents[0];
                if (!await this.deliver(next.event, next.data, this.syntheticReplayContext(handle))) return;
                handle.bufferedEvents.shift();
            }
        } finally {
            this.flushing.delete(handle);
        }
    }

    /**
     * Runs one event through its handler. {@code false} means the handler
     * could not apply it yet ("deferred") and the caller should keep it. A
     * missing or failing handler counts as taken: nothing waits for it.
     */
    private async deliver(eventName: string, data: string, ctx: BehaviorContext): Promise<boolean> {
        const handler = this.streamEventHandlers.get(eventName);
        if (!handler) return true;
        try {
            return (await handler(data, ctx)) !== "deferred";
        } catch (err) {
            console.error(`SuiEventBus: stream handler "${eventName}" failed`, err);
            return true;
        }
    }

    /**
     * Returns the DOM element a stream's events land in, if it is on screen.
     * Convention: the originating page renders an element with
     * {@code data-sui-stream-target="<channelId>"}, or simply with the
     * channel id as its id. Consulted per event (see
     * {@link #dispatchStreamEvent}) so an event that arrives before its
     * target is drawn waits in the buffer instead of missing it; which
     * streams a page shows is the page's own word, see {@link #applyPage}.
     */
    private findStreamTarget(channelId: string): HTMLElement | null {
        const sel = `[data-sui-stream-target="${cssEscape(channelId)}"]`;
        return this.root.querySelector<HTMLElement>(sel)
            ?? document.getElementById(channelId);
    }

    /** Builds a minimal BehaviorContext for replay (no source element / payload). */
    private syntheticReplayContext(stream: StreamHandle): BehaviorContext {
        return {
            trigger: { url: stream.returnHref, behavior: "STREAM" } as UiTrigger,
            payload: null,
            sourceElement: this.root,
            url: stream.returnHref,
            method: "POST",
            fetch: this.fetcher,
            bus: this,
        };
    }

    /** An immutable view of the registry, for listeners. */
    private streamSnapshot(): readonly StreamHandle[] {
        return Object.freeze(Array.from(this.streams.values()));
    }

    /**
     * Publishes the registry to the application and reaps whatever has
     * finished. Replaces the status toast this class used to draw: rendering
     * is the application's call, but the LIFECYCLE is not — a terminal stream
     * still holds an open connection and a registry slot, and the slot would
     * block the reconnect meant to replace it.
     */
    private notifyStreamState(): void {
        this.updateStreamWatchdog();
        for (const handle of this.streams.values()) {
            if (handle.state === "completed" || handle.state === "errored") {
                this.scheduleReap(handle);
            }
        }
        const snapshot = this.streamSnapshot();
        for (const listener of this.streamStateListeners) {
            try {
                listener(snapshot);
            } catch (err) {
                // A broken listener must never break the stream machinery.
                console.error("SuiEventBus: stream-state listener failed", err);
            }
        }
    }

    private isOpen(handle: StreamHandle): boolean {
        return handle.state === "idle" || handle.state === "running";
    }

    /**
     * Marks a stream that ended without anyone closing it as {@code errored}
     * and tells the listeners — unless it has left the registry or a
     * successor holds its slot, which means it was closed on purpose. It
     * stays listed until the reaper takes it, so the application sees the
     * page lose its stream instead of the stream silently vanishing.
     */
    private loseStream(handle: StreamHandle): void {
        if (this.streams.get(handle.channelId) !== handle || !this.isOpen(handle)) return;
        handle.state = "errored";
        try { handle.abort(); } catch { /* already gone */ }
        this.notifyStreamState();
    }

    /** Runs the watchdog while an open stream exists, and only then. */
    private updateStreamWatchdog(): void {
        const wanted = this.streamStaleAfterMs > 0
            && Array.from(this.streams.values()).some(h => this.isOpen(h));
        if (wanted && this.streamWatchdog === null) {
            this.lastWatchdogTick = Date.now();
            this.streamWatchdog = setInterval(() => this.checkStaleStreams(),
                SuiEventBus.STREAM_WATCHDOG_INTERVAL_MS);
            // Node only: the check alone must not keep a process alive.
            (this.streamWatchdog as { unref?: () => void }).unref?.();
        } else if (!wanted && this.streamWatchdog !== null) {
            clearInterval(this.streamWatchdog);
            this.streamWatchdog = null;
        }
    }

    /**
     * Takes every open stream that has been silent past the stale limit for
     * dead. A tick that comes far too late means the page itself was frozen
     * (a locked phone, a suspended tab): its streams had no chance to read
     * what may be waiting for them, so the verdict waits one more tick.
     */
    private checkStaleStreams(): void {
        const now = Date.now();
        if (now - this.lastWatchdogTick > 3 * SuiEventBus.STREAM_WATCHDOG_INTERVAL_MS) {
            this.watchdogGraceUntil = now + SuiEventBus.STREAM_WATCHDOG_INTERVAL_MS;
        }
        this.lastWatchdogTick = now;
        if (now < this.watchdogGraceUntil) return;
        for (const handle of Array.from(this.streams.values())) {
            if (this.isOpen(handle) && now - handle.lastActivityAt >= this.streamStaleAfterMs) {
                console.warn(`SuiEventBus: stream ${handle.channelId} silent for ${now - handle.lastActivityAt} ms, taken for lost`);
                this.loseStream(handle);
            }
        }
    }

    /**
     * Drops a finished stream after a grace period. The delay is not
     * cosmetic: it gives the application a window in which the finished
     * stream is still listed, which is what a "your answer is ready" surface
     * needs to have something to show.
     */
    private scheduleReap(handle: StreamHandle): void {
        if (this.streamReapers.has(handle.channelId)) return;
        const timer = setTimeout(() => {
            this.discardStream(handle);
            this.notifyStreamState();
        }, SuiEventBus.STREAM_REAP_DELAY_MS);
        this.streamReapers.set(handle.channelId, timer);
    }

    /**
     * Takes a stream out of the registry for good: cancels a pending reap,
     * closes the connection, forgets the handle. Closing matters — the
     * connection may still be open, and an untracked one would be joined by
     * a second on the next applyPage. Callers publish the change themselves,
     * since the reaper and a reconnect want it at different moments.
     */
    private discardStream(handle: StreamHandle): void {
        const reaper = this.streamReapers.get(handle.channelId);
        if (reaper !== undefined) {
            clearTimeout(reaper);
            this.streamReapers.delete(handle.channelId);
        }
        try { handle.abort(); } catch { /* already gone */ }
        // Only this handle: a POST stream may have taken the slot since.
        if (this.streams.get(handle.channelId) === handle) {
            this.streams.delete(handle.channelId);
        }
    }

    /**
     * Ensures the persistent body-level dialog host ({@code #sui-dialogs})
     * exists, with the bus's listeners bound to it. Dialogs are appended here
     * as {@code UiDialog} nodes (each a fixed-position {@code .sui-dialog-host}
     * overlay carrying its own id), so several can stack and each is removed
     * individually by a {@code REMOVE} patch on its id or by its close button.
     * The host sits at body level so it overlays {@code #sui-root}; its own
     * listeners are needed because that subtree is outside the root.
     */
    /**
     * Hands the renderer the model of a hybrid page.
     *
     * <p>Such a page arrives as finished HTML, so the renderer has drawn none
     * of it and knows what none of it is. The server parks the tree in a
     * `<script type="application/json" id="sui-model">` for exactly this, and
     * without it the first MERGE on a freshly loaded page would have nothing
     * to merge into.
     *
     * <p>Absent on a pure-SSR page (no client to read it) and on a page this
     * client rendered itself (it indexed as it drew) — neither is a problem,
     * so a missing element is silent.
     */
    private seedModelsFromDocument(): void {
        const element = document.getElementById("sui-model");
        const json = element?.textContent;
        if (!json) return;
        try {
            this.renderer.seedModels(JSON.parse(json));
        } catch (err) {
            console.warn("SuiEventBus: could not read the page model", err);
        }
    }

    /**
     * Picks up the request headers a server-rendered page carries in
     * `<script type="application/json" id="sui-request-headers">` — the
     * values a page fetched by the bus brings in its {@code requestHeaders}.
     */
    private seedRequestHeadersFromDocument(): void {
        this.sequentialTriggers = document.getElementById("sui-root")?.hasAttribute?.("data-sui-sequential-triggers") === true;
        const json = document.getElementById("sui-request-headers")?.textContent;
        if (!json) return;
        try {
            this.requestHeaders = nonEmptyHeaders(JSON.parse(json));
        } catch (err) {
            console.warn("SuiEventBus: could not read the page's request headers", err);
        }
    }

    /**
     * Opens the streams a server-rendered page names in
     * `<script type="application/json" id="sui-active-streams">` — what
     * {@link #applyPage} does for a page the bus fetched. On the next
     * microtask, so a fetcher the application sets right after constructing
     * the bus is the one the streams go out with.
     */
    private seedActiveStreamsFromDocument(): void {
        const json = document.getElementById("sui-active-streams")?.textContent;
        if (!json) return;
        let entries: NonNullable<UiPage["activeStreams"]>;
        try {
            entries = JSON.parse(json);
        } catch (err) {
            console.warn("SuiEventBus: could not read the page's active streams", err);
            return;
        }
        if (Array.isArray(entries) && entries.length > 0) queueMicrotask(() => this.reconnectMissingStreams(entries));
    }

    private ensureDialogHost(): HTMLElement {
        let host = document.getElementById("sui-dialogs");
        if (!host) {
            host = document.createElement("div");
            host.id = "sui-dialogs";
            host.className = "sui-dialogs";
            document.body.appendChild(host);
        }
        // Wire whichever host we ended up with, not only one we just made. A
        // server-rendered page arrives with this element already in the markup
        // and possibly with a dialog open inside it; finding one is no reason
        // to leave it inert — that dialog could not be closed and nothing in it
        // could be clicked. Re-wiring is harmless: installListenersOn passes
        // the same bound handlers every time, and addEventListener ignores a
        // duplicate.
        this.installListenersOn(host);
        // A field in a dialog asks for its suggestions with this bus's fetch too.
        try { wireSuggest(host, () => this.fetcher); } catch { /* ignore */ }
        host.setAttribute?.("data-sui-live", "");
        // inScope() consults this so events from within dialogs are handled.
        this.dialogListenerHost = host;
        // And the enhancers cover it, like the root: a host made anew after
        // the observer started is watched from now on (observing a target
        // twice only renews its options).
        this.autoObserver?.observe(host, { childList: true, subtree: true });
        return host;
    }

    /**
     * Replaces the dialog host's contents with the page's open dialogs. Called
     * on every full page render: the previous page's dialogs are cleared, then
     * each {@code UiDialog} in {@code dialogs} is rendered into the host. Empty
     * / undefined just clears the host.
     */
    private renderDialogs(dialogs: UiDialog[] | null | undefined): void {
        const host = this.ensureDialogHost();
        const html = (dialogs ?? []).map(d => this.renderer.render(d)).join("");
        host.innerHTML = html;
    }

    /**
     * Closes the dialog that {@code el} sits inside (its ×, backdrop, Escape).
     * A dialog with an {@code onClose} trigger is not removed here: the
     * trigger fires and the answer removes it — or keeps it, if the server
     * says so —, so the screen never disagrees with whoever owns the dialog.
     */
    private closeDialogAround(el: HTMLElement): void {
        const host = el.closest<HTMLElement>(".sui-dialog-host");
        if (!host) return;
        const onClose = this.parseTriggerAttr(host, "data-close-trigger");
        if (onClose) {
            void this.dispatch(onClose, host);
            return;
        }
        // Through the renderer, not host.remove(): closing by backdrop click
        // and closing because the server sent a REMOVE are the same event to
        // the person watching, so they get the same animation.
        this.renderer.removeAnimated(host);
    }

    /**
     * The topmost open dialog, for an Escape pressed with the focus outside
     * every dialog — unless the key is meant for what the focus is in: an
     * open menu, an open drawer's panel.
     */
    private escapableDialog(target: HTMLElement | null): HTMLElement | null {
        if (document.querySelector?.("details.sui-menu-button[open]")) return null;
        if (target?.closest?.(".sui-drawer--open .sui-drawer-panel, .sui-menu")) return null;
        const hosts = this.dialogListenerHost?.querySelectorAll?.<HTMLElement>(".sui-dialog-host");
        return hosts && hosts.length > 0 ? hosts[hosts.length - 1] : null;
    }

    /** Dialogs that were open at the last look, by id, so a re-render of one does not take the focus again. */
    private dialogsOpen = new Set<string>();

    /**
     * Moves the focus into a dialog that has just opened — its first field,
     * else the dialog box —, as a modal is expected to: Escape and typing
     * then reach it. A dialog that was open already keeps its focus as it is,
     * so a patch to it never makes the caret jump.
     */
    private focusOpenedDialogs(): void {
        const hosts = Array.from(this.dialogListenerHost?.querySelectorAll?.<HTMLElement>(".sui-dialog-host") ?? []);
        const isNew = (h: HTMLElement) => h.id ? !this.dialogsOpen.has(h.id) : !h.hasAttribute("data-sui-seen");
        const opened = hosts.filter(isNew);
        hosts.forEach(h => { if (!h.id) h.setAttribute("data-sui-seen", ""); });
        this.dialogsOpen = new Set(hosts.map(h => h.id).filter(Boolean));
        const top = opened[opened.length - 1];
        if (!top || top.contains(document.activeElement)) return;
        const field = Array.from(top.querySelectorAll<HTMLElement>(".sui-dialog-body input, .sui-dialog-body select, .sui-dialog-body textarea, .sui-dialog-body [contenteditable]"))
            .find(el => el.getAttribute("type") !== "hidden" && !el.hasAttribute("disabled"));
        const box = top.querySelector<HTMLElement>(".sui-dialog");
        if (!field && box && !box.hasAttribute("tabindex")) box.setAttribute("tabindex", "-1");
        (field ?? box)?.focus({ preventScroll: true });
    }

    // ── Automatic progressive enhancement ─────────────────────────────────────
    //
    // Some node types need a touch of post-render wiring that can't live in the
    // pure (SSR-shared) renderer: tab bars that collapse overflow into a "⋯"
    // menu, menu-button popovers, a menu's persisted collapse state. Rather than
    // make every app remember to call wireTabOverflow()/wireMenuButtons()/… by
    // hand, the bus watches its root and re-runs these enhancers whenever the DOM
    // changes — after a mount, a patch, an SSR hydrate, anything. They're all
    // idempotent, so re-running is cheap and safe. The standalone functions stay
    // exported for apps that render without a bus.
    //
    // The dialog host is watched and enhanced the same way: it sits outside the
    // root, and a RICHTEXT field in a dialog that nobody wires posts the HTML it
    // was served, whatever was typed. Two buses on one page share that host and
    // both enhance it, as both listen on it; the enhancers being idempotent,
    // the second pass finds nothing left to do.

    private autoObserver: MutationObserver | null = null;
    private enhanceScheduled = false;

    private installAutoEnhance(): void {
        if (typeof MutationObserver === "undefined") { this.enhance(); return; }
        this.autoObserver = new MutationObserver(() => this.scheduleEnhance());
        this.observeForEnhance();
        this.scheduleEnhance();   // handle SSR-hydrated content already in root
    }

    private observeForEnhance(): void {
        for (const target of this.enhanceTargets()) {
            this.autoObserver?.observe(target, { childList: true, subtree: true });
        }
    }

    /** The root, and the dialog host unless the root already contains it. */
    private enhanceTargets(): HTMLElement[] {
        const host = this.dialogListenerHost;
        return host && !this.root.contains?.(host) ? [this.root, host] : [this.root];
    }

    private scheduleEnhance(): void {
        if (this.enhanceScheduled) return;
        this.enhanceScheduled = true;
        const run = () => {
            this.enhanceScheduled = false;
            // The enhancers mutate the DOM (moving tabs into the overflow menu);
            // pause observation across the run so we don't self-trigger a loop.
            this.autoObserver?.disconnect();
            try { this.enhance(); } finally { this.observeForEnhance(); }
        };
        if (typeof requestAnimationFrame === "function") requestAnimationFrame(run);
        else setTimeout(run, 0);
    }

    /** Runs the idempotent post-render enhancers over the bus's root and its dialog host. */
    private enhance(): void {
        for (const target of this.enhanceTargets()) this.enhanceWithin(target);
        try { this.focusOpenedDialogs(); } catch { /* ignore */ }
        // Drawers: handle, minimize, close, Escape, resize — and the user's
        // changes reported to the server through onStateChange / onClose.
        // Document-wide, so once.
        try {
            wireDrawers(
                (drawer, state, closed) => this.drawerChanged(drawer, state, closed),
                (group, drawer) => this.stackChanged(group, drawer));
        } catch { /* ignore */ }
        // The DOM changed: a stream event that waited for its target may
        // have one now.
        for (const handle of this.streams.values()) {
            if (handle.bufferedEvents.length > 0) void this.flushBuffered(handle);
        }
    }

    /** The enhancers that work on one container. */
    private enhanceWithin(target: HTMLElement): void {
        try { restoreMenuState(target); } catch { /* ignore */ }
        // Rail fly-outs and tooltips: reachable by pointer, keyboard and touch,
        // and not clipped by a scrolling rail.
        try { wireRailFlyouts(target); } catch { /* ignore */ }
        // A plugin's node that arrived before its renderer (server-rendered,
        // or drawn before installAll finished) becomes the real thing.
        try { this.renderer.upgradePlaceholders?.(target); } catch { /* ignore */ }
        // One call covers every container marked data-sui-overflow="menu":
        // tab bars, header extras, application toolbars.
        try { wireOverflow(target); } catch { /* ignore */ }
        try { wireMenuButtons(target); } catch { /* ignore */ }
        // Live feeds marked .sui-autoscroll stick to their newest entry and
        // surface a jump-to-latest arrow when the user scrolls up.
        try { wireAutoScroll(target); } catch { /* ignore */ }
        // RICHTEXT fields: toolbar, paste hygiene, and the hidden input that
        // carries the HTML — plus a server value that a patch just changed.
        try { wireRichText(target); } catch { /* ignore */ }
        // Suggestions while typing (UiField.suggest): document listeners, set
        // up once; each pass hands over this bus's fetch for its fields.
        try { wireSuggest(target, () => this.fetcher); } catch { /* ignore */ }
    }

    /** Applies a {@link UiPatch} via the renderer. Convenience wrapper. */
    applyPatch(patch: UiPatch): void {
        // A patch may APPEND a dialog node into the dialog host (open) or
        // REMOVE one by id (close) — make sure the host exists first.
        this.ensureDialogHost();
        this.renderer.applyPatch(patch);
        if (patch?.toasts) showToasts(patch.toasts);
    }

    /**
     * Convenience boot: wires the {@code popstate} listener (if history is
     * enabled) and navigates to {@code initialHref}. Apps typically call
     * this from their entry-point script after wiring hooks.
     */
    start(initialHref: string): Promise<void> {
        if (this.historyEnabled) this.installPopstateListener();
        return this.navigate(initialHref);
    }

    private installPopstateListener(): void {
        if (this.popstateInstalled) return;
        this.popstateInstalled = true;
        window.addEventListener("popstate", () => {
            void this.navigate(window.location.pathname + window.location.search);
        });
    }

    // ── Helpers exposed for co-operating modules / custom behaviours ──────

    /** Invokes the configured fetcher. Lets custom behaviours share the auth wiring. */
    fetch(input: RequestInfo | URL, init?: RequestInit): Promise<Response> {
        return this.fetcher(input, init);
    }

    /** Applies the configured URL rewriter. */
    rewriteUrl(uiUrl: string): string {
        return this.rewriter(uiUrl);
    }

    /**
     * Routes a response through the 401 handler if it is a 401. Returns
     * {@code true} when the caller should abort. Pass {@code null} as
     * {@code ctx} from non-behaviour call sites (e.g. {@link #navigate}).
     */
    async handleUnauthenticated(res: Response, ctx: BehaviorContext | null): Promise<boolean> {
        if (res.status !== 401) return false;
        if (!this.unauthenticatedHandler) return true;
        const handled = await this.unauthenticatedHandler(res, ctx);
        return handled !== false;
    }

    /**
     * Invokes the configured fetcher and converts a rejected fetch (backend
     * unreachable, DNS failure, offline — the browser's {@code TypeError:
     * Failed to fetch}) into a routed {@link ErrorHandler} call plus a
     * {@code null} return. Every built-in fetching path goes through here so
     * a dead backend surfaces a visible error instead of an uncaught promise
     * rejection in the console.
     *
     * <p>Returns {@code null} when the request never produced a response —
     * callers must treat {@code null} as "already reported, stop".
     */
    private async safeFetch(url: string, init: RequestInit | undefined,
                            ctx: BehaviorContext | null): Promise<Response | null> {
        try {
            return await (ctx?.fetch ?? this.fetcher)(url, this.withJsonAccept(init));
        } catch (cause) {
            void this.reportError({ kind: "network", response: null, cause, url, ctx });
            return null;
        }
    }

    /**
     * Ensures every bus fetch advertises {@code Accept: application/json}. The
     * bus only ever consumes UiPage / UiPatch JSON, so this lets servers do
     * content negotiation: a backend can serve the SPA shell (text/html) on a
     * direct browser navigation to a URL while still returning JSON to the bus.
     * A caller's explicit Accept header (e.g. SSE's text/event-stream) is kept.
     */
    private withJsonAccept(init: RequestInit | undefined): RequestInit {
        const merged: RequestInit = { ...(init ?? {}) };
        const headers = new Headers(merged.headers);
        if (!headers.has("Accept")) headers.set("Accept", "application/json");
        merged.headers = headers;
        return merged;
    }

    /**
     * Routes a non-ok response through the {@link ErrorHandler}. Skips 401
     * (owned by {@link #handleUnauthenticated}). Returns {@code true} when an
     * error was reported so callers can {@code if (await reportHttpError(...))
     * return;} in one line.
     */
    private async reportHttpError(res: Response, url: string,
                                  ctx: BehaviorContext | null): Promise<boolean> {
        if (res.ok || res.status === 401) return false;
        await this.reportError({ kind: "http", response: res, cause: null, url, ctx });
        return true;
    }

    /** Dispatches an error to the configured handler, guarding against handler throws. */
    private async reportError(error: SuiFetchError): Promise<void> {
        try {
            await this.errorHandler(error);
        } catch (err) {
            console.error("SuiEventBus: error handler itself failed", err, error);
        }
    }

    /**
     * Default {@link ErrorHandler}: renders a red, sticky-ish error toast via
     * the same body-level toast container the server-driven toasts use, so a
     * failed fetch is visible without any app wiring. Network failures and
     * HTTP errors get distinct, human-readable copy from the
     * {@code suiI18n} catalog (see {@code i18n.ts} — register or activate a
     * locale bundle there); apps needing a different UX altogether replace
     * this via {@link #setOnError}.
     */
    showErrorToast(error: SuiFetchError): void {
        const toast: UiToast = error.kind === "network"
            ? {
                level: "ERROR",
                title: t("error.network.title"),
                message: t("error.network.message"),
                durationMs: 8000,
            }
            : {
                level: "ERROR",
                title: t("error.http.title"),
                message: t("error.http.message", { status: String(error.response?.status) }),
                durationMs: 8000,
            };
        showToasts([toast]);
    }

    // ── Trigger dispatch ──────────────────────────────────────────────────

    /**
     * Fires a trigger imperatively, as if a user had clicked an element
     * carrying it. The loading indicator is shown around the dispatch
     * according to {@link #setLoadingPolicy}.
     *
     * <p>While the page carries {@link UiPage#requestHeaders}, a trigger waits
     * for the one before it: the answer to the first may replace a value the
     * second has to send. So it does on a page marked
     * {@link UiPage#sequentialTriggers}: answers that build on each other —
     * patches against the page the previous answer left — must be applied in
     * the order they were given, and two requests side by side may come back
     * in either order.
     */
    dispatch(trigger: UiTrigger, sourceElement?: HTMLElement, files?: File[]): Promise<void> {
        if (!this.requestHeaders && !this.sequentialTriggers) return this.fire(trigger, sourceElement, files);
        const turn = this.triggerQueue.then(() => this.fire(trigger, sourceElement, files));
        this.triggerQueue = turn.catch(() => undefined);
        return turn;
    }

    /** {@link #dispatch}, now. */
    private async fire(trigger: UiTrigger, sourceElement?: HTMLElement, files?: File[]): Promise<void> {
        const ctx: BehaviorContext = {
            trigger,
            payload: trigger.payload ? this.collectPayload(trigger.payload) : null,
            sourceElement: sourceElement ?? this.root,
            url: this.rewriter(trigger.url ?? ""),
            method: (trigger.method ?? "GET").toUpperCase(),
            fetch: this.triggerFetch,
            bus: this,
            files,
        };
        const name = trigger.behavior ?? "APPLY_RESPONSE";
        const handler = this.behaviors.get(name);
        if (!handler) {
            console.warn(`SuiEventBus: no behaviour registered for "${name}"`);
            return;
        }
        const showLoading = this.shouldShowLoading(ctx);
        // Inline feedback on the very control the user clicked: an `is-loading`
        // class (CSS paints a small spinner and blocks re-clicks) plus
        // `aria-busy`. Tied to the same policy/lifecycle as the global loading
        // indicator, so a `manual` policy suppresses both. Only a concrete
        // source element is marked — an imperative dispatch() with no element
        // falls back to the root, which we never decorate.
        const busyEl = showLoading ? this.markBusy(sourceElement) : null;
        if (showLoading) this.renderer.showLoading();
        try {
            await handler(ctx);
        } catch (err) {
            console.error(`SuiEventBus: behaviour "${name}" failed`, err);
        } finally {
            if (showLoading) this.renderer.hideLoading();
            if (busyEl) this.clearBusy(busyEl);
        }
    }

    /**
     * Navigates as a click on {@code link} — a plain {@code [data-href]} entry
     * such as a menu item — and shows the link as busy meanwhile, the way
     * {@link #dispatch} does for a trigger. A page that takes a while to
     * arrive otherwise gives no sign that the click landed; a sidebar item
     * that stays inert for two seconds reads as broken, and is clicked again.
     * Honours the {@code "manual"} loading policy; a function policy is
     * about triggers and does not apply here.
     */
    private async navigateFrom(link: HTMLElement, href: string): Promise<void> {
        const busyEl = this.loadingPolicy === "manual" ? null : this.markBusy(link);
        try {
            await this.navigate(href);
        } finally {
            if (busyEl) this.clearBusy(busyEl);
        }
    }

    /**
     * Marks the clicked control as busy: adds `.is-loading` (CSS spinner +
     * pointer-events:none) and `aria-busy`. Skips the renderer root — that is
     * the fallback source for element-less imperative dispatches, and painting
     * a spinner across the whole surface is the global indicator's job, not
     * this one's. Returns the element so {@link #clearBusy} can undo it, or
     * null when nothing was marked.
     */
    private markBusy(el: HTMLElement | undefined): HTMLElement | null {
        if (!el || el === this.root) return null;
        el.classList.add("is-loading");
        el.setAttribute("aria-busy", "true");
        return el;
    }

    /** Reverts {@link #markBusy}. Safe on a since-detached element. */
    private clearBusy(el: HTMLElement): void {
        el.classList.remove("is-loading");
        el.removeAttribute("aria-busy");
    }

    private shouldShowLoading(ctx: BehaviorContext): boolean {
        if (this.loadingPolicy === "manual") return false;
        if (this.loadingPolicy === "auto") return true;
        return this.loadingPolicy(ctx);
    }

    // ── DOM wiring ────────────────────────────────────────────────────────

    private installRootListeners(): void {
        // The bus is scoped to its own root container. Apps that embed the
        // bus alongside other DOM (e.g. an editor preview with its own
        // suppression layer) are not affected by our listeners because they
        // never bubble out of {@code root}. Dialog overlays — which live at
        // body level for modal-stacking reasons — get the same listener set
        // bound dynamically by {@link #mountDialog}.
        this.installListenersOn(this.root);
    }

    /** Pre-bound handler set; keeps {@code add/removeEventListener} symmetric. */
    private boundHandlers: {
        click: (e: Event) => void;
        submit: (e: Event) => void;
        keydown: (e: Event) => void;
        change: (e: Event) => void;
        dblclick: (e: Event) => void;
        input: (e: Event) => void;
        mouseover: (e: Event) => void;
        mouseout: (e: Event) => void;
        dragover: (e: Event) => void;
        dragleave: (e: Event) => void;
        drop: (e: Event) => void;
    } | null = null;
    /** Dialog-host element we've attached listeners to; null until it is wired. */
    private dialogListenerHost: HTMLElement | null = null;

    private installListenersOn(target: HTMLElement): void {
        if (!this.boundHandlers) {
            this.boundHandlers = {
                click:     (e) => this.handleClick(e as MouseEvent),
                submit:    (e) => this.handleSubmit(e as SubmitEvent),
                keydown:   (e) => this.handleKeydown(e as KeyboardEvent),
                change:    (e) => this.handleChange(e),
                dblclick:  (e) => this.handleNodeEvent(e, "dblclick"),
                input:     (e) => this.handleNodeEvent(e, "input"),
                // mouseenter/leave don't bubble, so delegation uses the
                // bubbling mouseover/mouseout pair and filters out moves that
                // stay inside the same element (relatedTarget still inside).
                mouseover: (e) => this.handleHover(e as MouseEvent, "hover"),
                mouseout:  (e) => this.handleHover(e as MouseEvent, "leave"),
                dragover:  (e) => this.handleDragOver(e as DragEvent),
                dragleave: (e) => this.handleDragLeave(e as DragEvent),
                drop:      (e) => this.handleDrop(e as DragEvent),
            };
        }
        const h = this.boundHandlers;
        target.addEventListener("click",     h.click);
        target.addEventListener("submit",    h.submit);
        target.addEventListener("keydown",   h.keydown);
        target.addEventListener("change",    h.change);
        target.addEventListener("dblclick",  h.dblclick);
        target.addEventListener("input",     h.input);
        target.addEventListener("mouseover", h.mouseover);
        target.addEventListener("mouseout",  h.mouseout);
        target.addEventListener("dragover",  h.dragover);
        target.addEventListener("dragleave", h.dragleave);
        target.addEventListener("drop",      h.drop);
    }

    private removeListenersFrom(target: HTMLElement): void {
        if (!this.boundHandlers) return;
        const h = this.boundHandlers;
        target.removeEventListener("click",     h.click);
        target.removeEventListener("submit",    h.submit);
        target.removeEventListener("keydown",   h.keydown);
        target.removeEventListener("change",    h.change);
        target.removeEventListener("dblclick",  h.dblclick);
        target.removeEventListener("input",     h.input);
        target.removeEventListener("mouseover", h.mouseover);
        target.removeEventListener("mouseout",  h.mouseout);
        target.removeEventListener("dragover",  h.dragover);
        target.removeEventListener("dragleave", h.dragleave);
        target.removeEventListener("drop",      h.drop);
    }

    /**
     * Returns true when {@code el} is part of the SPA-controlled subtree —
     * either inside the renderer's root or inside a currently-open dialog
     * overlay. With listeners now bound directly to those subtrees,
     * inScope() is belt-and-braces: it filters out stray events (e.g. those
     * synthesised from Shadow DOM or composed-path quirks) but in practice
     * nothing outside scope will reach our handlers anyway.
     */
    private inScope(el: Element | null): boolean {
        if (!el) return false;
        if (this.root.contains(el)) return true;
        const dialog = this.dialogListenerHost;
        return !!dialog && dialog.contains(el);
    }

    /**
     * Submits the surrounding form when Enter is pressed inside a textarea
     * marked with {@code data-submit-on-enter}. The actual submit goes
     * through {@link HTMLFormElement#requestSubmit} so {@link #handleSubmit}
     * picks it up identically to a click on the primary button — no
     * separate dispatch path.
     */
    /**
     * Fires the surrounding form when an input marked
     * {@code data-submit-on-change} reports a {@code change} event. Works
     * for {@code <select>}, {@code <input type="checkbox">}, and any other
     * native control that bubbles {@code change}. Routes through
     * {@link HTMLFormElement#requestSubmit} so {@link #handleSubmit} picks
     * it up like a regular submit.
     *
     * <p>The pure-SSR path uses an inline auto-wiring script in
     * {@code UiPageHtmlMessageConverter} that does the same thing — the two
     * scripts are mutually exclusive (SPA bootstrap replaces the inline
     * script), so no double-submit guard is needed.
     */
    private handleChange(e: Event): void {
        const target = e.target as HTMLElement | null;
        if (!target) return;
        // File inputs (a FILE field or a UiUpload's hidden input) upload their
        // selected files instead of following the ordinary change path.
        if (target instanceof HTMLInputElement && target.type === "file") {
            this.handleFileSelection(target);
            return;
        }
        // An orderable checkbox group keeps its rows in order — checked first,
        // the rest in option order — before any trigger below collects the
        // value. A row already in place stays, so a change raised by the move
        // buttons (or anyone else) leaves the user's ordering alone.
        if (target instanceof HTMLInputElement && target.type === "checkbox") {
            settleOrderableChoice(target);
            // This change reports the group's current order too, so a move
            // announcement still pending for it would only repeat it.
            if (!choiceMoveAnnouncements.has(e)) cancelChoiceMove(target);
        }
        // A node-level change (UiNode.events) fires first — it sits on a
        // wrapper, so a field's own data-change-trigger below still wins for
        // the input itself.
        // A TIME field with a step: a value typed between the offered times
        // is rounded to the nearest one, so the form sends what the picker
        // would have chosen.
        if (target instanceof HTMLInputElement && target.type === "time" && target.step) {
            const snapped = snapTimeValue(target.value, Number(target.step));
            if (snapped !== target.value) target.value = snapped;
        }
        if (this.handleNodeEvent(e, "change")) return;
        // Field-level onChange trigger takes precedence over submitOnChange:
        // the control carries a data-change-trigger (a separate attribute from
        // the click-owned data-trigger, so the control still toggles/commits
        // natively on click). We dispatch it directly — folding in the
        // surrounding form's values as payload — instead of submitting the
        // whole form. Lets one field drive UI logic on its own.
        const changeRaw = target.dataset?.changeTrigger;
        if (changeRaw) {
            let trigger: UiTrigger | null = null;
            try { trigger = JSON.parse(changeRaw) as UiTrigger; }
            catch (err) { console.error("SuiEventBus: bad data-change-trigger JSON", err, changeRaw); }
            if (trigger) {
                this.inferImplicitPayload(trigger, target);
                void this.dispatch(trigger, target);
                return;
            }
        }
        if ((target as HTMLElement).dataset?.submitOnChange !== "true") return;
        const form = target.closest<HTMLFormElement>("form");
        if (form) form.requestSubmit();
    }

    // ── File upload (UiUpload drop zone + FILE field) ─────────────────────

    /**
     * Dispatches the upload trigger for a file {@code <input>} that just
     * changed. The trigger comes from the surrounding {@code [data-sui-upload]}
     * zone ({@code data-upload-trigger}) or, for a standalone FILE field, the
     * input's own {@code data-change-trigger}. The zone is passed as the source
     * element so the {@code UPLOAD} behaviour can read {@code data-sui-upload-name}.
     */
    private handleFileSelection(input: HTMLInputElement): void {
        const files = Array.from(input.files ?? []);
        if (files.length === 0) return;
        const zone = input.closest<HTMLElement>("[data-sui-upload]");
        const raw = zone?.dataset.uploadTrigger ?? input.dataset.changeTrigger;
        const trigger = this.parseTriggerJson(raw);
        if (!trigger) return;
        void this.dispatch(trigger, zone ?? input, files);
        // Let the same file be re-selected later (change won't fire otherwise).
        input.value = "";
    }

    /** The {@code [data-sui-upload]} zone an event landed in, or null. */
    private uploadZoneOf(e: Event): HTMLElement | null {
        const t = e.target as HTMLElement | null;
        return t && typeof t.closest === "function"
            ? t.closest<HTMLElement>("[data-sui-upload]")
            : null;
    }

    private handleDragOver(e: DragEvent): void {
        const zone = this.uploadZoneOf(e);
        if (!zone || !this.inScope(zone)) return;
        e.preventDefault(); // required so the following "drop" fires
        if (e.dataTransfer) e.dataTransfer.dropEffect = "copy";
        zone.classList.add("sui-upload--dragover");
    }

    private handleDragLeave(e: DragEvent): void {
        const zone = this.uploadZoneOf(e);
        // Only clear when the pointer actually left the zone (not a child).
        if (zone && !zone.contains(e.relatedTarget as Node | null)) {
            zone.classList.remove("sui-upload--dragover");
        }
    }

    private handleDrop(e: DragEvent): void {
        const zone = this.uploadZoneOf(e);
        if (!zone || !this.inScope(zone)) return;
        e.preventDefault();
        zone.classList.remove("sui-upload--dragover");
        const files = Array.from(e.dataTransfer?.files ?? []);
        if (files.length === 0) return;
        const trigger = this.parseTriggerJson(zone.dataset.uploadTrigger);
        if (!trigger) return;
        void this.dispatch(trigger, zone, files);
    }

    /** Parses a trigger from a raw JSON string, logging (not throwing) on error. */
    private parseTriggerJson(raw: string | undefined | null): UiTrigger | null {
        if (!raw) return null;
        try { return JSON.parse(raw) as UiTrigger; }
        catch (err) { console.error("SuiEventBus: bad upload-trigger JSON", err, raw); return null; }
    }

    private handleKeydown(e: KeyboardEvent): void {
        // Escape closes a dialog, the way its × does: the one the focus is
        // in, else the topmost open one — unless something took the key
        // first (an open menu, a drawer the focus is in).
        if (e.key === "Escape" && !e.defaultPrevented) {
            const target = e.target as HTMLElement | null;
            const host = target?.closest?.<HTMLElement>(".sui-dialog-host") ?? this.escapableDialog(target);
            if (host) {
                e.preventDefault();
                this.closeDialogAround(host);
            }
            return;
        }
        if (e.key !== "Enter" || e.shiftKey || e.isComposing) return;
        const target = e.target as HTMLElement | null;
        if (!(target instanceof HTMLTextAreaElement)) return;
        if (target.dataset.submitOnEnter !== "true") return;
        const form = target.closest("form");
        if (!form) return;
        e.preventDefault();
        // requestSubmit() (vs. submit()) fires the submit event, runs
        // constraint validation, and finds the form's default submitter —
        // exactly what we want so handleSubmit() picks it up.
        form.requestSubmit();
    }

    private async handleClick(e: MouseEvent): Promise<void> {
        const target = e.target as HTMLElement | null;
        if (!target) return;

        // Dialog close: button or anchor marked data-sui-dialog-close, or a
        // bare backdrop click. We swallow the SSR href navigation and remove
        // the overlay in place — the underlying page is still mounted, so
        // there's nothing to fetch. URL stays where it was (the dialog was
        // a layer on top, not a route).
        const closeEl = target.closest<HTMLElement>("[data-sui-dialog-close]");
        if (closeEl && closeEl.closest(".sui-dialog-host")) {
            e.preventDefault();
            this.closeDialogAround(closeEl);
            return;
        }

        // Orderable checkbox group: move a checked row one place up or down.
        // The neighbour moves rather than the row, so the pressed button keeps
        // focus and can be pressed again — unless the row just reached the
        // edge of the checked block, where the stylesheet hides that button;
        // focus then goes to the row's other button, or its box. The reorder is
        // a value change, announced once the clicks pause, so moving an entry
        // several places costs one onChange / submitOnChange, not one per step.
        const move = target.closest<HTMLElement>("[data-sui-move]");
        if (move && this.inScope(move)) {
            e.preventDefault();
            const row = move.closest<HTMLElement>(".sui-choice-row");
            const input = row?.querySelector<HTMLInputElement>("input[type=checkbox]");
            if (!row || !input?.checked) return;
            const up = move.dataset.suiMove === "up";
            const neighbour = (up ? row.previousElementSibling : row.nextElementSibling) as HTMLElement | null;
            if (!neighbour?.querySelector<HTMLInputElement>("input[type=checkbox]")?.checked) return;
            if (up) row.after(neighbour); else row.before(neighbour);
            if (getComputedStyle(move).visibility === "hidden") {
                const other = row.querySelector<HTMLElement>(`[data-sui-move="${up ? "down" : "up"}"]`);
                (other && getComputedStyle(other).visibility !== "hidden" ? other : input).focus();
            }
            announceChoiceMove(input);
            return;
        }

        // Menu hamburger: a purely client-side state cycle (expanded → rail →
        // hidden), like tab-switching. No server round-trip; the choice is
        // persisted to localStorage by applyMenuState. Handled before the
        // generic [data-trigger]/[data-action] paths so the toggle never
        // dispatches a fetch.
        // Password reveal: flip the sibling input between password/text and
        // mirror the state on the wrapper so CSS can swap the eye glyph.
        // Purely client-side — no trigger, no fetch.
        const pwToggle = target.closest<HTMLElement>("[data-sui-password-toggle]");
        if (pwToggle && this.inScope(pwToggle)) {
            e.preventDefault();
            const wrap = pwToggle.closest<HTMLElement>(".sui-input-reveal");
            const input = wrap?.querySelector<HTMLInputElement>("input");
            if (wrap && input) {
                const reveal = input.type === "password";
                input.type = reveal ? "text" : "password";
                wrap.classList.toggle("is-revealed", reveal);
            }
            return;
        }

        const menuToggle = target.closest<HTMLElement>("[data-menu-toggle]");
        if (menuToggle && this.inScope(menuToggle)) {
            e.preventDefault();
            const menu = document.getElementById(menuToggle.dataset.menuToggle!)
                ?? menuToggle.closest<HTMLElement>(".sui-menu");
            if (menu) applyMenuState(menu, nextMenuState(menu));
            return;
        }

        // Overlay backdrop: close the drawer (→ hidden) without cycling.
        const menuClose = target.closest<HTMLElement>("[data-menu-close]");
        if (menuClose && this.inScope(menuClose)) {
            e.preventDefault();
            const menu = document.getElementById(menuClose.dataset.menuClose!);
            if (menu) applyMenuState(menu, "hidden");
            return;
        }

        const tab = target.closest<HTMLElement>(".sui-tab");
        if (tab && this.inScope(tab)) {
            // SSR-style navigation tab: rendered as <a class="sui-tab"
            // href="…" data-href="…">. The href makes it work without JS;
            // here we intercept so the SPA can route through navigate()
            // instead of the browser doing a full page load. The plain
            // switchTab() panel-toggle path is only correct for the
            // SPA-only client-side tab variant (no data-href / no href).
            if (tab.dataset.href) {
                e.preventDefault();
                await this.navigate(tab.dataset.href);
                return;
            }
            if (tab instanceof HTMLAnchorElement && tab.getAttribute("href")) {
                e.preventDefault();
                await this.navigate(tab.getAttribute("href")!);
                return;
            }
            // selectOnClick:false hands the decision to the application: the
            // trigger still fires, but the panel stays where it is, so a
            // handler can gate the switch behind a confirmation, a permission
            // check or an unsaved-changes prompt — and then select a tab by
            // patching the section's initialSection.
            if (!tab.hasAttribute("data-sui-no-select")) this.switchTab(tab);
            // A section-entry may also carry an onClick trigger: fire it
            // alongside the panel switch (e.g. lazy-load the panel's content).
            const tabTrigger = this.parseTrigger(tab);
            if (tabTrigger) {
                this.inferImplicitPayload(tabTrigger, tab);
                await this.dispatch(tabTrigger, tab);
            }
            return;
        }

        const action = target.closest<HTMLElement>("[data-action]");
        if (action && this.inScope(action)) {
            // If this action sits inside a reload-on-submit form, let the
            // browser's native submit run instead of dispatching via fetch.
            // Without this the click would be swallowed and the native
            // navigation (the one that swaps the <head>) would never happen.
            const reloadForm = action.closest<HTMLFormElement>("form[data-sui-reload='true']");
            if (reloadForm) return;
            e.preventDefault();
            if (action.dataset.confirm && !window.confirm(action.dataset.confirm)) return;
            const trigger = this.parseTrigger(action) ?? this.ssrFormTrigger(action);
            if (trigger) {
                this.inferImplicitPayload(trigger, action);
                await this.dispatch(trigger, action);
            }
            return;
        }

        // A sortable table header with no data-trigger means the table has no
        // sortTrigger: nobody is going to re-sort this for us, so the browser
        // reorders the rows it already has. Headers that DO carry a trigger
        // fall through to the generic dispatch path below.
        const sortBtn = target.closest<HTMLElement>("[data-sui-sort]:not([data-trigger])");
        if (sortBtn && this.inScope(sortBtn)) {
            e.preventDefault();
            this.sortTableClientSide(sortBtn);
            return;
        }

        const link = target.closest<HTMLElement>("[data-trigger], [data-href]");
        if (link && this.inScope(link)) {
            e.preventDefault();
            // A menu item (or any triggerable) may carry data-confirm, just like
            // an action button — prompt before dispatching.
            if (link.dataset.confirm && !window.confirm(link.dataset.confirm)) return;
            const trigger = this.parseTrigger(link);
            if (trigger) {
                // A menu in a form's button bar is one of the form's buttons:
                // its entries send the form, like any button there. By the
                // form's id, not by where the open menu sits (it is fixed to
                // the window), so collectPayload finds the fields wherever.
                if (link.closest(".sui-form-footer .sui-menu-button--action")) this.inferImplicitPayload(trigger, link);
                await this.dispatch(trigger, link);
            } else if (link.dataset.href) {
                await this.navigateFrom(link, link.dataset.href);
            }
            return;
        }

        // Last: a node-level click (UiNode.events), which is how a plain
        // container becomes clickable. It runs only when nothing more specific
        // did — the innermost element wins, the container is the fallback. So a
        // button or link inside a clickable row keeps its own behaviour.
        if (this.handleNodeEvent(e, "click")) e.preventDefault();
    }

    /**
     * Best-effort client-side sort for a table without a {@code sortTrigger}.
     *
     * <p>Reads the table's serialised model from {@code data-node} (the same
     * mechanism row/column patches use), reorders {@code rows} by the clicked
     * column, records the new sort state on the model and re-renders the
     * table. Because it works on the model rather than the DOM, the header
     * indicator, {@code aria-sort} and any later patch all stay consistent.
     *
     * <p>Comparison is deliberately simple: numeric when both values parse as
     * finite numbers, otherwise a locale-aware string compare. Blank values
     * sort last in both directions — an empty cell is "no value", not "the
     * smallest value".
     *
     * <p>This only ever sees the rows currently in the DOM. For a paginated
     * table that is one page of many, which is why {@link UiTable} should
     * carry a {@code sortTrigger} whenever it carries {@code pagination}.
     */
    private sortTableClientSide(header: HTMLElement): void {
        const wrapper = header.closest<HTMLElement>('[data-sui="table"][data-node]');
        if (!wrapper) return;
        let model: {
            rows?: Array<{ data?: Record<string, unknown>; id?: string }>;
            sortColumn?: string;
            sortDirection?: string;
        };
        try { model = JSON.parse(wrapper.getAttribute("data-node")!); }
        catch (err) {
            console.warn("SuiEventBus: cannot sort, bad data-node JSON", err);
            return;
        }
        const key = header.dataset.suiSort ?? "";
        // The renderer already computed which direction this click means.
        const dir = header.dataset.suiSortDir === "DESC" ? "DESC" : "ASC";
        const factor = dir === "DESC" ? -1 : 1;

        const value = (row: { data?: Record<string, unknown>; id?: string }): unknown =>
            key === "id" ? (row.id ?? row.data?.["id"]) : row.data?.[key];
        const blank = (v: unknown): boolean => v == null || v === "";

        (model.rows ?? []).sort((a, b) => {
            const av = value(a), bv = value(b);
            // Blanks last, regardless of direction.
            if (blank(av) && blank(bv)) return 0;
            if (blank(av)) return 1;
            if (blank(bv)) return -1;
            const an = Number(av), bn = Number(bv);
            if (Number.isFinite(an) && Number.isFinite(bn)) return (an - bn) * factor;
            return String(av).localeCompare(String(bv), undefined, { numeric: true, sensitivity: "base" }) * factor;
        });

        model.sortColumn = key;
        model.sortDirection = dir;
        // Replace the wrapper itself, not its contents: data-node and the
        // header's aria-sort live on elements that innerHTML would not touch.
        this.renderer.replaceElement(wrapper, model as never);
    }


    /**
     * Generic {@code data-sui-on-<event>} dispatch — the mechanism behind
     * {@code UiNode.events}, which every node type inherits.
     *
     * <p>Walks up from the event target to the nearest ancestor carrying the
     * attribute for this event, so a click on a label inside a stack still
     * reaches the stack. Returns true when a trigger was dispatched, which lets
     * the click path skip its own handling.
     */
    private handleNodeEvent(e: Event, name: string): boolean {
        const target = e.target as HTMLElement | null;
        if (!target?.closest) return false;
        const el = target.closest<HTMLElement>(`[data-sui-on-${name}]`);
        if (!el || !this.inScope(el)) return false;
        const raw = el.getAttribute(`data-sui-on-${name}`);
        if (!raw) return false;
        let trigger: UiTrigger;
        try { trigger = JSON.parse(raw); }
        catch (err) {
            console.error(`SuiEventBus: bad data-sui-on-${name} JSON`, err, raw);
            return false;
        }
        // A node-level confirm applies to any event, same as on an action.
        if (el.dataset.confirm && !window.confirm(el.dataset.confirm)) return true;
        void this.dispatch(trigger, el);
        return true;
    }

    /**
     * hover / leave. {@code mouseenter} and {@code mouseleave} don't bubble, so
     * they can't be delegated from the root; we listen to the bubbling
     * {@code mouseover} / {@code mouseout} instead and drop the events that
     * merely move between descendants of the same element — otherwise a hover
     * trigger would fire again for every child the pointer crosses.
     */
    private handleHover(e: MouseEvent, name: "hover" | "leave"): void {
        const target = e.target as HTMLElement | null;
        const el = target?.closest?.<HTMLElement>(`[data-sui-on-${name}]`);
        if (!el) return;
        const related = e.relatedTarget as Node | null;
        if (related && el.contains(related)) return;   // still inside: not a real enter/leave
        this.handleNodeEvent(e, name);
    }

    private async handleSubmit(e: SubmitEvent): Promise<void> {
        const form = e.target as HTMLElement | null;
        if (!(form instanceof HTMLFormElement)) return;
        if (form.dataset.sui !== "form") return;
        // Reload-on-submit forms opt out of the SPA fetch path. Let the
        // browser navigate natively so anything outside #sui-root (the
        // theme stylesheet, the SPA bootstrap script) also gets refreshed.
        if (form.dataset.suiReload === "true") return;
        e.preventDefault();
        // The submit carries every group's current order; a move announcement
        // still pending would fire the same change again afterwards.
        form.querySelectorAll(".sui-choice-group--orderable").forEach(cancelChoiceMove);
        // Prefer the form's PRIMARY-styled action as the default submitter —
        // Enter should send/save, not fire whatever helper button happens to
        // come first in the footer (e.g. a chat form's attach "+").
        const submitter = (e.submitter as HTMLElement | null)
            ?? form.querySelector<HTMLElement>("button[type=submit][data-action]")
            ?? form.querySelector<HTMLElement>("[data-action].sui-btn--primary, [data-action].sui-icon-btn--primary")
            ?? form.querySelector<HTMLElement>("[data-action]");
        if (!submitter) return;
        if (submitter.dataset.confirm && !window.confirm(submitter.dataset.confirm)) return;
        const trigger = this.parseTrigger(submitter);
        if (!trigger) return;
        this.inferImplicitPayload(trigger, submitter);
        await this.dispatch(trigger, submitter);
    }

    /**
     * Mutates {@code trigger.payload} to point at the surrounding
     * {@code <form data-sui="form">}'s id when the action didn't declare an
     * explicit payload source. Matches native HTML-form submit semantics —
     * all named inputs in the enclosing form ride along — so a search action
     * built as {@code .dispatch("GET", "/admin/products")} without a node-id
     * still picks up the {@code ?q=…} from the surrounding form.
     *
     * <p>Called from both the click path (where the button intercepts before
     * the browser fires a submit event) and the submit path (Enter / native
     * form submit).
     */
    private inferImplicitPayload(trigger: UiTrigger, sourceElement: HTMLElement): void {
        if (trigger.payload) return;
        const form = sourceElement.closest<HTMLFormElement>("form[data-sui='form']");
        if (form && form.id) {
            trigger.payload = form.id;
        }
    }

    /**
     * A drawer the user opened, minimized or closed: its onStateChange fires
     * with {state} filled in, and a close by the X fires onClose as well.
     */
    private drawerChanged(drawer: HTMLElement, state: DrawerState, closedByUser: boolean): void {
        const fire = (attr: string): void => {
            const trigger = this.parseTriggerAttr(drawer, attr);
            if (!trigger) return;
            if (trigger.url) trigger.url = trigger.url.split("{state}").join(encodeURIComponent(state.toUpperCase()));
            void this.dispatch(trigger, drawer);
        };
        fire("data-state-trigger");
        if (closedByUser) fire("data-close-trigger");
    }

    /**
     * The user brought another drawer of a STACK group to the front: the
     * group's onActiveChange fires with {id} filled in.
     */
    private stackChanged(group: HTMLElement, drawer: HTMLElement): void {
        const trigger = this.parseTriggerAttr(group, "data-active-trigger");
        if (!trigger) return;
        if (trigger.url) trigger.url = trigger.url.split("{id}").join(encodeURIComponent(drawer.id));
        void this.dispatch(trigger, group);
    }

    private parseTriggerAttr(el: HTMLElement, attr: string): UiTrigger | null {
        const raw = el.getAttribute(attr);
        if (!raw) return null;
        try {
            return JSON.parse(raw) as UiTrigger;
        } catch (err) {
            console.error(`SuiEventBus: bad ${attr} JSON`, err, raw);
            return null;
        }
    }

    private switchTab(tab: HTMLElement): void {
        const tabsBar = tab.closest<HTMLElement>(".sui-tabs");
        if (!tabsBar) return;
        const section = tabsBar.closest<HTMLElement>(".sui-section");
        const scope: HTMLElement = section ?? this.root;
        scope.querySelectorAll<HTMLElement>(":scope > .sui-panels > .sui-panel")
             .forEach(p => p.hidden = true);
        tabsBar.querySelectorAll<HTMLElement>(".sui-tab")
               .forEach(t => t.classList.remove("active"));
        tab.classList.add("active");
        const targetId = tab.dataset.target;
        if (targetId) {
            const panel = document.getElementById(targetId);
            if (panel) panel.hidden = false;
        }
    }

    /**
     * The trigger of a standalone SSR action, which lives on the form and not
     * on the button.
     *
     * <p>An action that is not already inside a `UiForm` renders JS-free as a
     * `<form>` wrapping a `<button type="submit">`. The trigger goes on the
     * form — it is the outermost element, which is where an id goes in every
     * other node, and the form is what a browser without JS actually submits.
     * The button carries `data-action` and nothing else.
     *
     * <p>So the click path, which lands on the button, found no trigger and
     * had already called preventDefault: the native submit was cancelled and
     * nothing took its place. Every standalone action on a hybrid page was
     * inert, silently.
     *
     * <p>Only that wrapper is consulted, never any ancestor with a trigger: a
     * button inside a clickable row must keep its own behaviour rather than
     * inheriting the row's.
     */
    private ssrFormTrigger(el: HTMLElement): UiTrigger | null {
        const form = el.closest<HTMLElement>("form.sui-ssr-form[data-trigger]");
        return form ? this.parseTrigger(form) : null;
    }

    private parseTrigger(el: HTMLElement): UiTrigger | null {
        const raw = el.dataset.trigger;
        if (!raw) return null;
        try {
            return JSON.parse(raw) as UiTrigger;
        } catch (err) {
            console.error("SuiEventBus: bad data-trigger JSON", err, raw);
            return null;
        }
    }

    /**
     * Collects editable field values from a {@code UiForm}-like node by id.
     *
     * <p>Walks every named {@code <input>}/{@code <select>}/{@code <textarea>}
     * inside the form and reads its value. The semantic type ({@code NUMBER},
     * {@code CURRENCY}, …) is taken from {@code data-sui-type} on the
     * control — both the SPA renderer and the SSR Handlebars template emit
     * it, so this one code path serves both modes.
     */
    private collectPayload(nodeId: string): Record<string, unknown> {
        const el = document.getElementById(nodeId);
        if (!el) return {};
        return harvestNamedControls(el);
    }

    // ── Built-in behaviours ───────────────────────────────────────────────

    private registerDefaultBehaviors(): void {
        this.registerBehavior("APPLY_RESPONSE", (ctx) => this.applyResponseBehavior(ctx));
        this.registerBehavior("STREAM",         (ctx) => this.streamBehavior(ctx));
        this.registerBehavior("DOWNLOAD",       (ctx) => this.downloadBehavior(ctx));
        this.registerBehavior("OPEN_IN_TAB",    (ctx) => this.openInTabBehavior(ctx));
        this.registerBehavior("INVOKE",         (ctx) => this.invokeBehavior(ctx));
        this.registerBehavior("PATCH",          (ctx) => this.inlinePatchBehavior(ctx));
        this.registerBehavior("UPLOAD",         (ctx) => this.uploadBehavior(ctx));
    }

    /**
     * Built-in {@code UPLOAD} behaviour: POSTs {@code ctx.files} to
     * {@code ctx.url} as {@code multipart/form-data} and applies the response
     * through the configured {@link ResponseHandler} — same as a normal
     * fetch, but with a file body. The multipart field name comes from the
     * source element's {@code data-sui-upload-name} (or its {@code name}),
     * falling back to {@code "files"}. Fired by a {@code UiUpload} drop zone
     * or a {@code FILE} field's change.
     *
     * <p>A trigger that names a {@code payload} node sends that node's values
     * along as form fields beside the files, written the way a GET writes
     * them into the query string ({@link flatPairs}): a checkbox is
     * {@code true}/{@code false}, a list one field per entry, an empty value
     * no field at all. Without a payload the request is the files alone.
     */
    private async uploadBehavior(ctx: BehaviorContext): Promise<void> {
        const files = ctx.files ?? [];
        if (files.length === 0) return;
        const src = ctx.sourceElement;
        const name = src?.dataset?.suiUploadName
            || (src instanceof HTMLInputElement ? src.name : "")
            || "files";
        const form = new FormData();
        for (const file of files) form.append(name, file, file.name);
        // The file input may sit inside the payload node: its own value is a
        // fake path, and the name belongs to the files.
        for (const [key, value] of flatPairs(ctx.payload ?? {})) {
            if (key !== name) form.append(key, value);
        }
        // Don't set Content-Type — the browser adds the multipart boundary.
        const method = ctx.method === "GET" ? "POST" : ctx.method;
        const res = await this.safeFetch(ctx.url, { method, body: form }, ctx);
        if (!res) return; // network failure already reported
        if (await this.handleUnauthenticated(res, ctx)) return;
        if (await this.reportHttpError(res, ctx.url, ctx)) return;
        const ct = res.headers.get("content-type") ?? "";
        const body = ct.includes("application/json") ? await res.json() : null;
        await this.responseHandler(body, ctx.url, this);
    }

    /**
     * Built-in {@code PATCH} behaviour: applies the {@link UiPatch} carried
     * inline on the trigger ({@code trigger.patch}) — no server call, no JS
     * handler. The patch is baked into the trigger at render time, so this is
     * the leanest way to express static, known-ahead UI logic: a list row
     * that fills a detail panel, a button that opens a fixed dialog, a toggle
     * that reveals another field — all with zero round-trip.
     */
    private inlinePatchBehavior(ctx: BehaviorContext): void {
        const patch = ctx.trigger.patch;
        if (!patch) {
            console.warn("SuiEventBus: PATCH trigger has no inline patch", ctx.trigger);
            return;
        }
        this.applyPatch(patch);
    }

    /**
     * Built-in {@code INVOKE} behaviour: looks up the client handler named by
     * {@code trigger.handler} and runs it — no network. A returned
     * {@link UiPage} / {@link UiPatch} is applied through the configured
     * {@link ResponseHandler} (same path a fetched response takes), so a
     * handler can swap the page, open a dialog, or emit a partial patch. A
     * {@code void} return means the handler already applied its own changes.
     */
    private async invokeBehavior(ctx: BehaviorContext): Promise<void> {
        const name = ctx.trigger.handler;
        if (!name) {
            console.warn("SuiEventBus: INVOKE trigger has no handler name", ctx.trigger);
            return;
        }
        const handler = this.clientHandlers.get(name);
        if (!handler) {
            console.warn(`SuiEventBus: no client handler registered for "${name}"`);
            return;
        }
        const result = await handler(ctx);
        if (result == null) return; // handler applied its own changes
        await this.responseHandler(result, undefined, this);
    }

    private async applyResponseBehavior(ctx: BehaviorContext): Promise<void> {
        const init: RequestInit = { method: ctx.method };
        let url = ctx.url;
        if (ctx.payload != null) {
            // GET/HEAD can't carry a body — fold the payload into the query
            // string instead, matching native <form method="GET"> semantics.
            // For body-bearing verbs we send JSON; the server is expected to
            // accept it (or expose a sibling form-encoded endpoint).
            if (ctx.method === "GET" || ctx.method === "HEAD") {
                url = appendQuery(url, ctx.payload);
            } else {
                init.headers = { "Content-Type": "application/json" };
                init.body = JSON.stringify(ctx.payload);
            }
        }
        const res = await this.safeFetch(url, init, ctx);
        if (!res) return; // network failure already reported
        if (await this.handleUnauthenticated(res, ctx)) return;
        if (await this.reportHttpError(res, url, ctx)) return;
        const ct = res.headers.get("content-type") ?? "";
        const body = ct.includes("application/json") ? await res.json() : null;
        // Pass the resolved URL (with query) as the navigation fallback so
        // pushState lands on a reload-safe address bar value for GET forms.
        await this.responseHandler(body, url, this);
    }

    private async downloadBehavior(ctx: BehaviorContext): Promise<void> {
        const res = await this.safeFetch(ctx.url, { method: ctx.method }, ctx);
        if (!res) return; // network failure already reported
        if (await this.handleUnauthenticated(res, ctx)) return;
        if (await this.reportHttpError(res, ctx.url, ctx)) return;
        const disp = res.headers.get("content-disposition") ?? "";
        const m = disp.match(/filename\*?=(?:UTF-8'')?["']?([^"';]+)["']?/i);
        const fallback = ctx.url.split("/").pop() ?? "download";
        const filename = m?.[1] ?? fallback;
        const blob = await res.blob();
        const blobUrl = URL.createObjectURL(blob);
        const a = document.createElement("a");
        a.href = blobUrl;
        a.download = filename;
        document.body.appendChild(a);
        a.click();
        a.remove();
        setTimeout(() => URL.revokeObjectURL(blobUrl), 1000);
    }

    private async openInTabBehavior(ctx: BehaviorContext): Promise<void> {
        const res = await this.safeFetch(ctx.url, { method: ctx.method }, ctx);
        if (!res) return; // network failure already reported
        if (await this.handleUnauthenticated(res, ctx)) return;
        if (await this.reportHttpError(res, ctx.url, ctx)) return;
        const blob = await res.blob();
        const blobUrl = URL.createObjectURL(blob);
        window.open(blobUrl, "_blank", "noopener");
        setTimeout(() => URL.revokeObjectURL(blobUrl), 60_000);
    }

    private async streamBehavior(ctx: BehaviorContext): Promise<void> {
        const abortController = new AbortController();
        const init: RequestInit = {
            method: ctx.method === "GET" ? "POST" : ctx.method,
            headers: { "Accept": "text/event-stream" },
            signal: abortController.signal,
        };
        if (ctx.payload != null) {
            (init.headers as Record<string, string>)["Content-Type"] = "application/json";
            init.body = JSON.stringify(ctx.payload);
        }
        const res = await this.safeFetch(ctx.url, init, ctx);
        if (!res) return; // network failure already reported
        if (await this.handleUnauthenticated(res, ctx)) return;
        if (await this.reportHttpError(res, ctx.url, ctx)) return;
        if (!res.body) {
            console.warn("SuiEventBus: STREAM got no body", ctx.url);
            return;
        }
        // Register the stream so it survives DOM swaps. The channel id is
        // taken from a response header so the same id can be used by the
        // originating page to mark its re-mount target. Falls back to a
        // random id when the server doesn't expose one (e.g. third-party
        // streams not under our control).
        const channelId = res.headers.get("Sui-Stream-Channel")
            ?? `sse-${crypto.randomUUID()}`;
        const label = res.headers.get("Sui-Stream-Label") ?? "Agent";
        // The "return-to-stream-source" href the status toast links to.
        // Prefer an explicit header from the server; fall back to the
        // address bar (the user was on the page that started the stream).
        const returnHref = res.headers.get("Sui-Stream-Return-Href")
            ?? window.location.pathname + window.location.search;
        const handle: StreamHandle = {
            channelId,
            returnHref,
            label,
            // A POST stream carries no page identity of its own; the toast
            // falls back to generic wording for it.
            returnLabel: "",
            state: "running",
            bufferedEvents: [],
            pageAttached: true,          // started from the page that is showing
            lastSeq: 0,
            lastActivityAt: Date.now(),
            abort: () => abortController.abort(),
        };
        // A page that shows a session stream already holds a GET connection
        // to this very channel (see openReconnectStream); the POST that sends
        // a message answers on the same channel and takes over the slot. The
        // connection it takes over from has to go with the handle, or every
        // message would leave one more open connection behind.
        const previous = this.streams.get(channelId);
        if (previous) this.discardStream(previous);
        this.streams.set(channelId, handle);
        this.notifyStreamState();

        // Fire-and-forget the reader. We deliberately do NOT await it from
        // here — the dispatch caller (showLoading wrapper, click handler)
        // should return as soon as the request is in flight, so the user
        // can navigate away without blocking. The reader keeps running
        // until the server closes it or {@code handle.abort()} is called.
        void this.consumeSse(res.body, ctx, handle).catch(err => {
            if (isAbort(err)) return;   // closed on purpose: nothing went wrong
            console.warn(`SuiEventBus: stream ${channelId} aborted`, err);
            handle.state = "errored";
            this.notifyStreamState();
        });
    }

    private async consumeSse(body: ReadableStream<Uint8Array>,
                             ctx: BehaviorContext,
                             handle: StreamHandle): Promise<void> {
        const reader = body.getReader();
        const decoder = new TextDecoder();
        let buf = "";
        try {
            while (true) {
                const { done, value } = await reader.read();
                if (done) break;
                // Anything counts as a sign of life, a heartbeat comment too.
                handle.lastActivityAt = Date.now();
                buf += decoder.decode(value, { stream: true });
                const events = buf.split(/\r?\n\r?\n/);
                buf = events.pop() ?? "";
                for (const block of events) {
                    if (!block.trim()) continue;
                    let eventName: string | null = null;
                    let eventId: number | null = null;
                    const dataLines: string[] = [];
                    for (const raw of block.split(/\r?\n/)) {
                        if (raw.startsWith("event:")) eventName = raw.slice(6).trim();
                        else if (raw.startsWith("data:")) dataLines.push(raw.slice(5));
                        else if (raw.startsWith("id:")) {
                            const n = Number.parseInt(raw.slice(3).trim(), 10);
                            if (Number.isFinite(n)) eventId = n;
                        }
                    }
                    // Server publishes the channel's monotonic seq as the SSE
                    // id; track it so a reconnect can pass lastSeq and skip
                    // events we already saw.
                    if (eventId != null && eventId > handle.lastSeq) handle.lastSeq = eventId;
                    // A block with neither event name nor data is not an
                    // event: a comment line (the heartbeat a server sends to
                    // keep the connection alive, or the note that a stream
                    // has attached) or a bare id. Dispatching it as "message"
                    // used to promote a quiet stream to running every
                    // twenty-odd seconds.
                    if (eventName == null && dataLines.length === 0) continue;
                    eventName ??= "message";
                    const data = dataLines.join("\n");
                    // An event means work is being produced; "done" ends that
                    // without ending the stream. A finished turn the user is
                    // not looking at becomes "completed" so the status toast
                    // can offer the answer.
                    if (eventName === "done") {
                        handle.state = handle.pageAttached ? "idle" : "completed";
                    } else if (handle.state === "idle") {
                        handle.state = "running";
                    }
                    await this.dispatchStreamEvent(eventName, data, ctx, handle);
                    this.notifyStreamState();
                }
            }
        } finally {
            // The reader closed (server done, network drop, or explicit abort).
            // Mark the stream completed if it wasn't already errored; status
            // toast picks this up on its next update.
            if (handle.state === "running") handle.state = "completed";
            // An idle stream that ends while it still holds its slot was not
            // closed on purpose — discardStream and a successor both take the
            // slot first — so the page has lost it: report it as errored
            // rather than drop it, or the page would go deaf unnoticed. The
            // entry does not block a reconnect: reconnectMissingStreams
            // replaces errored handles, and the reaper clears it meanwhile.
            this.loseStream(handle);
            this.notifyStreamState();
        }
    }

    /**
     * Routes one live SSE event to its registered handler. An event whose
     * target is not on screen — the user navigated away mid-stream, or the
     * page is announced but not drawn yet — waits on the handle, behind
     * whatever already waits there, and lands in order once the target is
     * there (see {@link #flushBuffered}). A handler that answers
     * {@code "deferred"} puts the event back in the same queue.
     */
    private async dispatchStreamEvent(eventName: string, data: string,
                                      ctx: BehaviorContext,
                                      handle: StreamHandle): Promise<void> {
        if (handle.bufferedEvents.length > 0) await this.flushBuffered(handle);
        // Not deliverable, or older events still waiting: queue, keep order.
        if (!this.canReceive(handle, eventName) || handle.bufferedEvents.length > 0) {
            handle.bufferedEvents.push({ event: eventName, data });
            return;
        }
        if (!await this.deliver(eventName, data, ctx)) {
            handle.bufferedEvents.push({ event: eventName, data });
        }
    }
}

/**
 * Default response handler. Applies one of three shapes:
 * <ul>
 *   <li>a {@link UiPage} — an object with {@code node} / {@code navigate}
 *       (full swap + pushState);</li>
 *   <li>a {@link UiPatch} — an object with a {@code patches} array
 *       (in-place);</li>
 *   <li>an <b>array</b> of {@code UiPatch} / {@code UiPage} — applied in
 *       order. This is how a server returns <em>multiple patches</em> from a
 *       single {@code APPLY_RESPONSE}: several envelopes, each free to carry
 *       its own toasts / dialog. (A single {@code UiPatch} is an object whose
 *       {@code patches} property is the array; the multi-patch case is a
 *       top-level array of such objects — so the two never collide.)</li>
 * </ul>
 * Unknown shapes log and no-op.
 */
const defaultResponseHandler: ResponseHandler = (body, fallbackHref, bus) => {
    if (body == null) return;
    if (Array.isArray(body)) {
        for (const item of body) applyResponseItem(item, fallbackHref, bus);
        return;
    }
    applyResponseItem(body, fallbackHref, bus);
};

/** Applies a single UiPage / UiPatch, branching on its shape. */
function applyResponseItem(body: unknown, fallbackHref: string | undefined, bus: SuiEventBus): void {
    if (body == null) return;
    const b = body as { patches?: unknown; node?: unknown; navigate?: unknown };
    if (Array.isArray(b.patches)) {
        bus.applyPatch(body as UiPatch);
    } else if (b.node || b.navigate) {
        bus.applyPage(body as UiPage, fallbackHref);
    } else {
        console.warn("SuiEventBus: response body matches neither UiPage nor UiPatch", body);
    }
}

// ── Helpers ─────────────────────────────────────────────────────────────────

/**
 * The stream event whose data is a {@link UiTrigger} the bus fires through
 * {@link SuiEventBus#dispatch}: "fetch what changed" from a server that
 * only knows that something did. Needs no target element.
 */
export const TRIGGER_EVENT = "trigger";

/** A copy of {@code headers} when it names any, else null. */
function nonEmptyHeaders(headers: Record<string, string> | null | undefined): Record<string, string> | null {
    return headers && typeof headers === "object" && Object.keys(headers).length > 0 ? { ...headers } : null;
}

/** Whether a request goes to this page's own origin; a relative url does, wherever the bus runs. */
function isSameOrigin(input: RequestInfo | URL): boolean {
    const href = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
    try {
        const base = typeof location === "undefined" ? undefined : location.href;
        const target = new URL(href, base);
        return base !== undefined && target.origin === new URL(base).origin;
    } catch {
        // No base to resolve against: only a relative url fails to parse.
        return typeof location === "undefined";
    }
}

function readInputValue(
    input: HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement,
    type?: string,
): unknown {
    if (input instanceof HTMLInputElement && input.type === "checkbox") {
        return input.checked;
    }
    if (input instanceof HTMLSelectElement && input.multiple) {
        return Array.from(input.selectedOptions, o => o.value);
    }
    const raw = (input as HTMLInputElement).value;
    if (raw === "") return null;
    switch (type) {
        case "NUMBER":
        case "CURRENCY":
        case "PERCENT":
            return Number(raw);
        default:
            return raw;
    }
}

/**
 * Minimal CSS attribute-selector escape. Native {@code CSS.escape} would do
 * a fuller job but the field ids we receive from the server are JSON-safe
 * identifiers — backslash-escaping double quotes is enough in practice and
 * keeps this file dependency-free.
 */
/**
 * The resume URL with exactly one {@code lastSeq}: the known last event id when
 * there is one, otherwise the value the URL came with, otherwise 0. The URL
 * stays as relative as it was given.
 */
export function withLastSeq(resumeUrl: string, knownLastSeq: number): { href: string; lastSeq: number } {
    const hashAt = resumeUrl.indexOf("#");
    const hash = hashAt >= 0 ? resumeUrl.slice(hashAt) : "";
    const beforeHash = hashAt >= 0 ? resumeUrl.slice(0, hashAt) : resumeUrl;
    const queryAt = beforeHash.indexOf("?");
    const path = queryAt >= 0 ? beforeHash.slice(0, queryAt) : beforeHash;
    const params = new URLSearchParams(queryAt >= 0 ? beforeHash.slice(queryAt + 1) : "");
    const given = Number.parseInt(params.get("lastSeq") ?? "", 10);
    const lastSeq = knownLastSeq > 0 ? knownLastSeq : (Number.isFinite(given) && given > 0 ? given : 0);
    params.delete("lastSeq");
    params.append("lastSeq", String(lastSeq));
    return { href: `${path}?${params.toString()}${hash}`, lastSeq };
}

/** True for the rejection a fetch reader produces when its controller aborts. */
function isAbort(err: unknown): boolean {
    return typeof err === "object" && err !== null && (err as { name?: string }).name === "AbortError";
}

/** Buses alive on this page, by {@link SuiEventBus#id}. */
const liveBuses = new Map<string, SuiEventBus>();
let busCounter = 0;

/** Every bus on this page, in the order they were created. */
export function suiBuses(): SuiEventBus[] {
    return Array.from(liveBuses.values());
}

/** The bus with this id, or undefined. */
export function suiBus(id: string): SuiEventBus | undefined {
    return liveBuses.get(id);
}

/** What a control says right now, as one comparable value. */
function controlState(control: HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement): string {
    if (control instanceof HTMLInputElement && (control.type === "checkbox" || control.type === "radio")) {
        return control.checked ? "on" : "off";
    }
    if (control instanceof HTMLSelectElement && control.multiple) {
        return Array.from(control.selectedOptions, o => o.value).join("\u0000");
    }
    return String(control.value ?? "");
}

/**
 * Whether a control that just changed reports it. A radio only ever reports
 * becoming the chosen one — the browser fires nothing on the one that lost
 * the dot, and neither do we.
 */
function speaks(control: HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement): boolean {
    return !(control instanceof HTMLInputElement && control.type === "radio" && !control.checked);
}

/**
 * Writes a value into one control, the way the control expects it: a
 * checkbox is ticked, a radio or a multi-select option is chosen when the
 * value names it, everything else takes the text.
 */
function writeControl(control: HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement, value: unknown): void {
    const wanted = Array.isArray(value) ? value.map(String) : null;
    if (control instanceof HTMLInputElement && (control.type === "checkbox" || control.type === "radio")) {
        // A group shares one name: the value says which of them are on. A lone
        // checkbox has no value of its own, so it follows the truthiness.
        const isGroupMember = control.value !== "" && control.value !== "on";
        control.checked = wanted ? wanted.includes(control.value)
            : isGroupMember ? String(value) === control.value
            : !!value;
        return;
    }
    if (control instanceof HTMLSelectElement && control.multiple) {
        for (const option of Array.from(control.options)) {
            option.selected = wanted ? wanted.includes(option.value) : option.value === String(value ?? "");
        }
        return;
    }
    control.value = value == null ? "" : String(value);
}

function cssEscape(value: string): string {
    return value.replace(/(["\\])/g, "\\$1");
}

/**
 * A payload as name/text pairs — how it travels where there is no JSON: in a
 * query string ({@link appendQuery}) and beside the files of an upload.
 * {@code null}/{@code undefined} values are dropped, an array is one pair per
 * entry, an object is JSON-stringified.
 */
function flatPairs(payload: Record<string, unknown>): [string, string][] {
    const pairs: [string, string][] = [];
    for (const [k, v] of Object.entries(payload)) {
        if (v == null) continue;
        if (Array.isArray(v)) {
            for (const item of v) {
                if (item != null) pairs.push([k, String(item)]);
            }
        } else if (typeof v === "object") {
            pairs.push([k, JSON.stringify(v)]);
        } else {
            pairs.push([k, String(v)]);
        }
    }
    return pairs;
}

/**
 * Folds a flat key/value payload into the given URL's query string. Used by
 * GET-bound actions (search forms, paging links) so the resolved URL is the
 * one the user sees in the address bar — reload-safe and bookmarkable.
 *
 * <ul>
 *   <li>{@code null}/{@code undefined} values are dropped (matches native
 *       form behaviour for empty optional fields).</li>
 *   <li>Arrays expand to repeated {@code key=value} pairs.</li>
 *   <li>Objects are JSON-stringified — uncommon for GET but keeps callers
 *       from silently losing data.</li>
 * </ul>
 */
function appendQuery(url: string, payload: Record<string, unknown>): string {
    const params = new URLSearchParams();
    for (const [k, v] of flatPairs(payload)) params.append(k, v);
    const qs = params.toString();
    if (!qs) return url;
    const sep = url.includes("?") ? "&" : "?";
    return url + sep + qs;
}

/**
 * Puts a row of an orderable checkbox group where it belongs after its box
 * changed ({@link seatAfterToggle}): a tick joins the end of the checked rows
 * unless it is already among them, an untick returns to its option place — the
 * order a server re-render produces too. Nothing moves when the row is in
 * place, and when it does move, a box that had focus gets it back: taking a
 * focused element out of the document drops focus to the body.
 */
function settleOrderableChoice(input: HTMLInputElement): void {
    const row = input.closest<HTMLElement>(".sui-choice-row");
    const group = row?.closest<HTMLElement>(".sui-choice-group--orderable");
    if (!row || !group) return;
    const rows = Array.from(group.querySelectorAll<HTMLElement>(":scope > .sui-choice-row"));
    const at = rows.indexOf(row);
    const seat = seatAfterToggle(rows.map(r => ({
        checked: r.querySelector<HTMLInputElement>("input[type=checkbox]")?.checked === true,
        index: Number(r.dataset.suiIndex),
    })), at);
    if (seat === at) return;
    const focused = row.contains(document.activeElement) ? document.activeElement as HTMLElement : null;
    group.insertBefore(row, rows.filter(r => r !== row)[seat] ?? null);
    focused?.focus({ preventScroll: true });
}

/** How long move clicks must pause before the reorder is announced as a change. */
const CHOICE_MOVE_SETTLE_MS = 400;
const pendingChoiceMoves = new WeakMap<Element, number>();
/** The change events {@link announceChoiceMove} raised — the ones that must not cancel themselves. */
const choiceMoveAnnouncements = new WeakSet<Event>();

/**
 * Announces a reorder in an orderable group as a {@code change} on the moved
 * box, once the move clicks pause for {@link CHOICE_MOVE_SETTLE_MS}. The value
 * is read when the event fires, so the last order is the one that is sent. A
 * tick or a submit in the meantime reports the order itself and cancels it
 * ({@link cancelChoiceMove}).
 */
function announceChoiceMove(input: HTMLInputElement): void {
    const group = input.closest(".sui-choice-group") ?? input;
    clearTimeout(pendingChoiceMoves.get(group));
    pendingChoiceMoves.set(group, window.setTimeout(() => {
        pendingChoiceMoves.delete(group);
        if (!input.isConnected) return;
        const change = new Event("change", { bubbles: true });
        choiceMoveAnnouncements.add(change);
        input.dispatchEvent(change);
    }, CHOICE_MOVE_SETTLE_MS));
}

/** Drops the move announcement pending for the group an element belongs to, if any. */
function cancelChoiceMove(el: Element): void {
    const group = el.closest(".sui-choice-group") ?? el;
    const timer = pendingChoiceMoves.get(group);
    if (timer === undefined) return;
    clearTimeout(timer);
    pendingChoiceMoves.delete(group);
}

/**
 * Walks every named editable control inside the given root and returns
 * {@code name → value}. Mirrors native HTML-form semantics with one twist:
 * the semantic field type comes from {@code data-sui-type} on the control
 * (e.g. {@code NUMBER}, {@code CURRENCY}, {@code BOOLEAN}), so {@code <input
 * type="number">}-shaped controls keep the distinction between
 * {@code NUMBER} and {@code CURRENCY} even though they share an HTML type.
 *
 * <p>Skips:
 * <ul>
 *   <li>controls without {@code name}</li>
 *   <li>{@code name="_method"} — Spring's hidden-method override is for
 *       form-encoded bodies; the JSON path uses the real HTTP verb.</li>
 *   <li>unchecked radio buttons (only the selected one contributes) — except
 *       that an expanded {@code SELECT} with nothing chosen still submits its
 *       name, as {@code null}. (A dropdown never gets there: a browser selects
 *       its first option when none is marked.)</li>
 * </ul>
 *
 * <p>The checkboxes of an expanded {@code MULTISELECT} share one name and fold
 * into a single list of the checked values, in document order — which is the
 * order an orderable one shows — and empty when none is checked. A lone
 * checkbox still submits its own {@code true}/{@code false}.
 */
function harvestNamedControls(root: HTMLElement): Record<string, unknown> {
    const out: Record<string, unknown> = {};
    const controls = Array.from(
        root.querySelectorAll<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>(
            "input[name], select[name], textarea[name]"));
    // A field that is its own control has nothing below it — a HIDDEN field is
    // the input. Asked by type, never by whether the element has a name: a
    // form's named getter answers the <input name="name"> it holds, so a form
    // with a field called "name" would have looked like a control itself and
    // put a key nobody asked for into every payload it sends.
    if (root instanceof HTMLInputElement || root instanceof HTMLSelectElement
        || root instanceof HTMLTextAreaElement) {
        if (root.name) controls.unshift(root);
    }
    for (const ctrl of controls) {
        const name = ctrl.name;
        if (!name || name === "_method") continue;
        const suiType = ctrl.dataset.suiType;
        if (ctrl instanceof HTMLInputElement && ctrl.type === "checkbox" && suiType === "MULTISELECT") {
            const checked = Array.isArray(out[name]) ? out[name] as string[] : (out[name] = []) as string[];
            if (ctrl.checked) checked.push(ctrl.value);
            continue;
        }
        if (ctrl instanceof HTMLInputElement && ctrl.type === "radio" && !ctrl.checked) {
            if (suiType === "SELECT" && !(name in out)) out[name] = null;
            continue;
        }
        // A MULTISELECT with suggestions: a hidden input per chip.
        if (ctrl instanceof HTMLInputElement && ctrl.type === "hidden" && suiType === "MULTISELECT") {
            const picked = Array.isArray(out[name]) ? out[name] as string[] : (out[name] = []) as string[];
            picked.push(ctrl.value);
            continue;
        }
        out[name] = readInputValue(ctrl, ctrl.dataset.suiType);
    }
    // …and one without chips still says so: an empty list, not a missing key.
    const chipLists = Array.from(root.querySelectorAll<HTMLElement>("[data-sui-chips]"));
    if (root.getAttribute?.("data-sui-chips") != null) chipLists.unshift(root);
    for (const list of chipLists) {
        const name = list.getAttribute("data-sui-chips");
        if (name && !(name in out)) out[name] = [];
    }
    return out;
}

// ── Toasts ──────────────────────────────────────────────────────────────────

/**
 * Appends one or more toasts to the body-level toast container. Survives
 * page swaps because the container lives outside {@code #sui-root} (the SSR
 * converter renders it as a sibling). Auto-dismisses each toast after its
 * {@code durationMs}; a non-positive duration is treated as sticky and only
 * goes away via the close button.
 */
function showToasts(toasts: UiToast[]): void {
    if (!toasts || toasts.length === 0) return;
    const container = ensureToastContainer();
    for (const t of toasts) container.appendChild(renderToastElement(t));
}

function ensureToastContainer(): HTMLElement {
    let el = document.getElementById("sui-toast-container");
    if (el) return el;
    el = document.createElement("div");
    el.id = "sui-toast-container";
    el.className = "sui-toast-container";
    document.body.appendChild(el);
    return el;
}

/** One status glyph per level — a coloured icon reads as a status far better
 *  than a coloured edge, and matches how the rest of the UI signals state. */
const TOAST_ICON: Record<string, string> = {
    info:    "info",
    success: "success",
    warn:    "warning",
    error:   "error",
};

function renderToastElement(t: UiToast): HTMLElement {
    const level = (t.level ?? "INFO").toLowerCase();
    const el = document.createElement("div");
    el.className = `sui-toast sui-toast--${level}`;
    el.setAttribute("role", "status");

    const iconName = TOAST_ICON[level] ?? "info";
    const iconHtml = renderIcon(iconName);
    if (iconHtml) {
        const icon = document.createElement("span");
        icon.className = "sui-toast-icon";
        icon.setAttribute("aria-hidden", "true");
        icon.innerHTML = iconHtml;
        el.appendChild(icon);
    }

    // Title + message share a column so the icon aligns with the first line.
    const body = document.createElement("div");
    body.className = "sui-toast-body";
    if (t.title) {
        const title = document.createElement("div");
        title.className = "sui-toast-title";
        title.textContent = t.title;
        body.appendChild(title);
    }
    const msg = document.createElement("div");
    msg.className = "sui-toast-message";
    msg.textContent = t.message ?? "";
    body.appendChild(msg);
    el.appendChild(body);
    const close = document.createElement("button");
    close.type = "button";
    close.className = "sui-toast-close";
    close.setAttribute("aria-label", "Close");
    close.textContent = "×";
    close.addEventListener("click", () => el.remove());
    el.appendChild(close);

    const duration = t.durationMs;
    if (duration && duration > 0) {
        setTimeout(() => {
            el.classList.add("sui-toast--leaving");
            // CSS animation duration (200ms) before removing from DOM —
            // matches the keyframes in sui.css.
            setTimeout(() => el.remove(), 200);
        }, duration);
    }
    return el;
}
