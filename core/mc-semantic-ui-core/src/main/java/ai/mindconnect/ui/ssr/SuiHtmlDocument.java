package ai.mindconnect.ui.ssr;

import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiToast;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Set;

/**
 * Wraps a rendered {@link UiPage} in a whole HTML document: head, theme
 * stylesheets, the {@code #sui-root} body, dialog host, toast container and
 * the script that brings it to life.
 *
 * <p>Knows no web framework. {@link UiPageHtmlMessageConverter} uses it under
 * Spring MVC; any other host (a JDK server, Quarkus) calls {@link #render}
 * itself and gets the same markup.
 */
public final class SuiHtmlDocument {

    /** Element the hybrid document parks its model in, for the SPA to seed from. */
    public static final String MODEL_ELEMENT_ID = "sui-model";
    /** Element the hybrid document parks the page's request headers in. */
    public static final String REQUEST_HEADERS_ELEMENT_ID = "sui-request-headers";
    /** Element the hybrid document parks the page's active streams in. */
    public static final String ACTIVE_STREAMS_ELEMENT_ID = "sui-active-streams";

    private static final String THEME_LIGHT = "light";
    private static final String THEME_SBB   = "sbb";
    /** Themes that layer on sui.css, each as {@code /sui/sui-<name>.css}. */
    private static final Set<String> OVERLAY_THEMES =
            Set.of("dark", "compact", "clody", "gipiti", "sorbet", "amethyst");

    /**
     * What varies per request.
     *
     * @param theme        one of the built-in theme names; unknown or null means {@code light}
     * @param bootstrapUrl url of the SPA bootstrap module, or null for a pure-SSR page
     * @param headTags     HTML spliced verbatim into {@code <head>}, or null
     */
    public record Options(String theme, String bootstrapUrl, String headTags) {
        public static Options defaults() {
            return new Options(null, null, null);
        }
    }

    private final SuiServerRenderer renderer;
    /**
     * Serialises the model for {@link #renderModel}. Extension node types
     * register through Jackson's ServiceLoader, so a page carrying a chart or
     * a markdown block seeds as readily as one that does not.
     */
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    public SuiHtmlDocument(SuiServerRenderer renderer) {
        this.renderer = renderer;
    }

    public String render(UiPage page) {
        return render(page, Options.defaults());
    }

    public String render(UiPage page, Options options) {
        String html = renderer.renderPage(page);
        String theme = theme(options.theme());
        String bootstrapUrl = options.bootstrapUrl() == null || options.bootstrapUrl().isBlank()
                ? null : options.bootstrapUrl();

        // The body always wraps the rendered HTML in #sui-root so a SPA
        // bootstrap (if loaded) can attach to it. The wrapper is harmless
        // in pure SSR — it's a single div around the content.
        String body = (Boolean.TRUE.equals(page.getSequentialTriggers()) && bootstrapUrl != null
                ? "<div id=\"sui-root\" data-sui-sequential-triggers>" : "<div id=\"sui-root\">") + html + "</div>";
        String scriptTag = bootstrapUrl == null
                ? SSR_AUTO_WIRING_SCRIPT
                : "<script type=\"module\" src=\"" + escapeAttr(bootstrapUrl) + "\"></script>";
        String model = bootstrapUrl == null ? "" : renderModel(page) + renderRequestHeaders(page)
                + renderActiveStreams(page);

        return "<!DOCTYPE html>\n<html class=\"sui-theme-" + theme + "\"><head><meta charset=\"UTF-8\">"
                + themeStylesheets(theme)
                + (options.headTags() == null ? "" : options.headTags())
                + "</head><body>"
                + body
                + renderDialogHost(page)
                + renderToastContainer(page)
                + model
                + scriptTag
                + "</body></html>";
    }

    /** The theme to use for {@code requested}: itself when known, {@code light} otherwise. */
    public static String theme(String requested) {
        return THEME_SBB.equals(requested) || (requested != null && OVERLAY_THEMES.contains(requested))
                ? requested : THEME_LIGHT;
    }

    /**
     * Emits the page's own model as JSON, for the SPA to seed itself from.
     *
     * <p>A hybrid page arrives as finished HTML: the client never rendered it,
     * so it knows what every element looks like and nothing about what any of
     * them <em>are</em>. That is enough until a patch wants to change part of
     * a node and leave the rest — {@code MERGE} — which needs the rest.
     *
     * <p>One blob at the end of the body rather than a model on every element:
     * the tree is already being serialised on this request, and writing it
     * once costs a fraction of writing each node's share of it into an
     * attribute. Only hybrid pages carry it; a pure-SSR page has no client to
     * read it.
     *
     * <p>It goes in a {@code <script type="application/json">}, where the only
     * character that can end the block early is a literal {@code </script>} in
     * the data — so that one sequence is escaped and nothing else has to be.
     */
    private String renderModel(UiPage page) {
        try {
            var json = mapper.writeValueAsString(page.getNode());
            return "<script type=\"application/json\" id=\"" + MODEL_ELEMENT_ID + "\">"
                    + json.replace("</", "<\\/")
                    + "</script>";
        } catch (Exception e) {
            // A page that renders but cannot be serialised is still a page.
            // Losing MERGE beats losing the screen.
            return "";
        }
    }

    /**
     * Emits {@link UiPage#getRequestHeaders()} for the SPA to send with its
     * triggers: the client cannot read the headers of the response that
     * delivered the document, so the values ride in it, like the model.
     */
    private String renderRequestHeaders(UiPage page) {
        if (page.getRequestHeaders() == null || page.getRequestHeaders().isEmpty()) return "";
        try {
            return "<script type=\"application/json\" id=\"" + REQUEST_HEADERS_ELEMENT_ID + "\">"
                    + mapper.writeValueAsString(page.getRequestHeaders()).replace("</", "<\\/")
                    + "</script>";
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Emits {@link UiPage#getActiveStreams()} for the SPA to open: a page the
     * client fetched opens them when it is applied, and a server-rendered one
     * is never applied, so they ride in the document, like the model.
     */
    private String renderActiveStreams(UiPage page) {
        if (page.getActiveStreams() == null || page.getActiveStreams().isEmpty()) return "";
        try {
            return "<script type=\"application/json\" id=\"" + ACTIVE_STREAMS_ELEMENT_ID + "\">"
                    + mapper.writeValueAsString(page.getActiveStreams()).replace("</", "<\\/")
                    + "</script>";
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Emits the body-level {@code #sui-dialogs} host and paints each open
     * dialog ({@link UiPage#getDialogs()}) into it via the node renderer. The
     * host is always present (even when empty) so the SPA EventBus can find it
     * by id to APPEND / REMOVE dialogs later. Each {@code UiDialog} renders as
     * its own {@code .sui-dialog-host} (fixed-position overlay), so multiple
     * dialogs stack by id.
     */
    private String renderDialogHost(UiPage page) {
        StringBuilder sb = new StringBuilder();
        sb.append("<div id=\"sui-dialogs\" class=\"sui-dialogs\">");
        if (page.getDialogs() != null) {
            for (UiDialog d : page.getDialogs()) {
                sb.append(renderer.render(d));
            }
        }
        sb.append("</div>");
        return sb.toString();
    }

    /**
     * Emits the toast container with each toast as a child {@code <div>}.
     * The container is always present (even when empty) so the SPA
     * EventBus can find it later by id to append new toasts. The inline
     * auto-wiring script handles auto-dismiss in pure SSR.
     */
    private static String renderToastContainer(UiPage page) {
        StringBuilder sb = new StringBuilder();
        sb.append("<div id=\"sui-toast-container\" class=\"sui-toast-container\">");
        if (page.getToasts() != null) {
            for (UiToast t : page.getToasts()) {
                sb.append(renderToast(t));
            }
        }
        sb.append("</div>");
        return sb.toString();
    }

    /**
     * One toast → one {@code .sui-toast} card. Carries {@code data-duration-ms}
     * so the auto-dismiss script can read the per-toast timeout; sticky toasts
     * (duration ≤ 0) get {@code data-duration-ms="0"} which the script treats
     * as "don't dismiss".
     */
    private static String renderToast(UiToast t) {
        String level = t.getLevel() == null ? "INFO" : t.getLevel().name();
        String cls   = "sui-toast sui-toast--" + level.toLowerCase();
        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"").append(cls).append("\"")
          .append(" data-duration-ms=\"").append(Math.max(0, t.getDurationMs())).append("\"")
          .append(" role=\"status\">");
        if (t.getTitle() != null && !t.getTitle().isBlank()) {
            sb.append("<div class=\"sui-toast-title\">").append(escapeHtml(t.getTitle())).append("</div>");
        }
        sb.append("<div class=\"sui-toast-message\">").append(escapeHtml(t.getMessage() == null ? "" : t.getMessage())).append("</div>");
        sb.append("<button type=\"button\" class=\"sui-toast-close\" aria-label=\"Close\">×</button>");
        sb.append("</div>");
        return sb.toString();
    }

    /**
     * Inline auto-wiring script shipped with every pure-SSR response (i.e. no
     * SPA bootstrap). Keeps a couple of opt-in behaviours working without
     * pulling in the full EventBus:
     *
     * <ul>
     *   <li>{@code data-submit-on-change} on a control → fire
     *       {@code form.requestSubmit()} on change. Lets {@code UiField.submitOnChange()}
     *       drive "instant" controls like a theme picker dropdown in pure
     *       SSR mode too.</li>
     *   <li>{@code .sui-toast[data-duration-ms]} → schedule self-removal
     *       after that many milliseconds (skipped when ≤ 0 = sticky).</li>
     *   <li>{@code .sui-toast-close} click → remove parent toast.</li>
     * </ul>
     *
     * Tiny enough to inline; replaced by the SPA bootstrap script when SPA
     * mode is active (the EventBus handles the same behaviours).
     */
    private static final String SSR_AUTO_WIRING_SCRIPT =
            "<script>(function(){"
            // submit-on-change
            + "document.addEventListener('change',function(e){"
            + "var t=e.target;"
            + "if(!t||t.dataset.submitOnChange!=='true')return;"
            + "var f=t.form||t.closest('form');"
            + "if(f&&f.requestSubmit)f.requestSubmit();"
            + "});"
            // CSRF: a POST form submits the token the page carries as a hidden field
            + "var cm=document.querySelector('meta[name=\"_csrf\"]');"
            + "if(cm){var cp=document.querySelector('meta[name=\"_csrf_parameter\"]');"
            + "var pn=(cp&&cp.content)||'_csrf';"
            + "Array.prototype.forEach.call(document.querySelectorAll('form'),function(f){"
            + "if((f.getAttribute('method')||'get').toLowerCase()==='get'||f.querySelector('input[name=\"'+pn+'\"]'))return;"
            + "var i=document.createElement('input');i.type='hidden';i.name=pn;i.value=cm.content;f.appendChild(i);"
            + "});}"
            // toast close button
            + "document.addEventListener('click',function(e){"
            + "var b=e.target&&e.target.closest&&e.target.closest('.sui-toast-close');"
            + "if(!b)return;"
            + "var t=b.closest('.sui-toast');"
            + "if(t)t.remove();"
            + "});"
            // toast auto-dismiss
            + "function arm(t){"
            + "var d=parseInt(t.dataset.durationMs||'0',10);"
            + "if(!d||d<=0)return;"
            + "setTimeout(function(){t.classList.add('sui-toast--leaving');"
            + "setTimeout(function(){t.remove();},200);},d);"
            + "}"
            + "Array.prototype.forEach.call(document.querySelectorAll('.sui-toast'),arm);"
            + "})();</script>";

    /**
     * Picks the right stylesheet(s) for the theme. Light is the default; an
     * overlay stacks its sheet on top of sui.css; sbb replaces sui.css entirely.
     */
    static String themeStylesheets(String theme) {
        if (THEME_SBB.equals(theme)) return "<link rel=\"stylesheet\" href=\"/sui/sui-sbb.css\">";
        String base = "<link rel=\"stylesheet\" href=\"/sui/sui.css\">";
        return (theme != null && OVERLAY_THEMES.contains(theme))
                ? base + "<link rel=\"stylesheet\" href=\"/sui/sui-" + theme + ".css\">"
                : base;
    }

    static String escapeAttr(String s) {
        return s.replace("&", "&amp;").replace("\"", "&quot;");
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
