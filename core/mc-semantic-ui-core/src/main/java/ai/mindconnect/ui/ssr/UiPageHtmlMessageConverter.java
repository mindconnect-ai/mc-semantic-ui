package ai.mindconnect.ui.ssr;

import ai.mindconnect.ui.model.UiPage;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.AbstractHttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.io.IOException;
import java.lang.reflect.Modifier;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Renders {@link UiPage} return values to {@code text/html} via the
 * {@link SuiServerRenderer} when the client's {@code Accept} header asks for
 * HTML. Slots in alongside Spring's regular JSON converter — Spring picks
 * whichever converter the negotiated content type matches, so the same
 * controller method serves both modes:
 *
 * <ul>
 *   <li>{@code Accept: text/html}  → this converter (server-side HTML)</li>
 *   <li>{@code Accept: application/json} → Jackson converter (SPA / JSON)</li>
 * </ul>
 *
 * <h2>SPA takeover</h2>
 * A controller that wants the SSR-first / SPA-takeover flow sets the
 * request attribute {@value #SPA_BOOTSTRAP_ATTRIBUTE} to the URL of a
 * bootstrap script. The converter then emits the same fully-rendered
 * markup BUT inside an addressable {@code <div id="sui-root">} wrapper
 * and adds a {@code <script type="module">} tag at the end of the body.
 * The script is responsible for attaching a {@code SuiEventBus} to the
 * root — from there, subsequent navigations switch to JSON / SPA
 * automatically. Reload still works because the URL is real (the next
 * GET re-runs SSR).
 *
 * <p>Read side is intentionally not supported: {@code UiPage} is a
 * server-to-client document, never a request body.
 */
public class UiPageHtmlMessageConverter extends AbstractHttpMessageConverter<UiPage> {

    /**
     * Request attribute that, when set to a non-blank string, makes the
     * converter emit a SPA-takeover-ready HTML document: addressable
     * root + bootstrap script. The string value is the URL of the
     * {@code <script type="module">} to load.
     */
    public static final String SPA_BOOTSTRAP_ATTRIBUTE = "mindconnect.sui.spa.bootstrap";

    /**
     * Request attribute that, when set to a non-null string, is injected
     * verbatim into the {@code <head>} of the response HTML. Used by apps
     * to add extra CSS/JS/meta tags on a per-request basis without
     * overriding the whole document template. Empty string = no addition.
     */
    public static final String EXTRA_HEAD_ATTRIBUTE = "mindconnect.sui.extra.head";

    /** Element the hybrid document parks its model in, for the SPA to seed from. */
    public static final String MODEL_ELEMENT_ID = SuiHtmlDocument.MODEL_ELEMENT_ID;

    /**
     * Request attribute selecting which theme stylesheet to load. Value is
     * a {@link String} matching one of the built-in theme names: {@code "light"}
     * (default), {@code "sbb"}, or one of the overlays {@code "dark"},
     * {@code "compact"}, {@code "clody"}, {@code "gipiti"}, {@code "sorbet"},
     * {@code "amethyst"}. Unknown / null falls back to {@code light}.
     *
     * <p>Effect on the rendered HTML:
     * <ul>
     *   <li>{@code light}: only {@code /sui/sui.css}.</li>
     *   <li>an overlay, e.g. {@code dark}: {@code /sui/sui.css} +
     *       {@code /sui/sui-dark.css} — the theme sheet only restyles on top,
     *       scoped to its class on {@code <html>}.</li>
     *   <li>{@code sbb}: {@code /sui/sui-sbb.css} <strong>instead of</strong>
     *       sui.css — a fully self-contained stylesheet.</li>
     * </ul>
     * The {@code <html>} element also gets a {@code class="sui-theme-…"} so
     * the theme CSS scope rules match.
     */
    public static final String THEME_ATTRIBUTE = "mindconnect.sui.theme";

    /** Builds the document around the rendered page; knows nothing of Spring. */
    private final SuiHtmlDocument document;

    /**
     * The stylesheets of the asset registry, linked in every page's head so
     * an extension's CSS is there before the first paint. Null without one.
     */
    private final ai.mindconnect.ui.assets.SuiAssetRegistry assets;

    public UiPageHtmlMessageConverter(SuiServerRenderer renderer) {
        this(renderer, null);
    }

    /** With the stylesheets of {@code assets} linked in every page's head. */
    public UiPageHtmlMessageConverter(SuiServerRenderer renderer, ai.mindconnect.ui.assets.SuiAssetRegistry assets) {
        super(StandardCharsets.UTF_8, MediaType.TEXT_HTML);
        this.document = new SuiHtmlDocument(renderer);
        this.assets = assets;
    }

    @Override
    protected boolean supports(Class<?> clazz) {
        return UiPage.class.isAssignableFrom(clazz);
    }

    @Override
    protected UiPage readInternal(Class<? extends UiPage> clazz, HttpInputMessage inputMessage)
            throws IOException, HttpMessageNotReadableException {
        throw new HttpMessageNotReadableException(
                "UiPage is server-rendered; reading it from HTML is not supported", inputMessage);
    }

    @Override
    protected void writeInternal(UiPage page, HttpOutputMessage outputMessage)
            throws IOException, HttpMessageNotWritableException {
        String headTags = (assets == null ? "" : assets.headTags(currentContextPath()))
                + csrfMetaTags(RequestContextHolder.getRequestAttributes())
                + currentExtraHead();
        String document = this.document.render(page,
                new SuiHtmlDocument.Options(currentTheme(), currentBootstrapUrl(), headTags));
        outputMessage.getBody().write(document.getBytes(StandardCharsets.UTF_8));
    }


    /**
     * Reads {@link #SPA_BOOTSTRAP_ATTRIBUTE} off the current request, if
     * any. Returns the URL when present and non-blank, else {@code null}
     * (= pure SSR, no SPA script injected).
     */
    private static String currentBootstrapUrl() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs == null) return null;
        Object value = attrs.getAttribute(SPA_BOOTSTRAP_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        if (value instanceof String s && !s.isBlank()) return s;
        return null;
    }

    /** Request attribute under which Spring Security exposes the request's {@code CsrfToken}. */
    static final String CSRF_ATTRIBUTE = "_csrf";

    /**
     * The request's CSRF token as {@code <meta name="_csrf">}, {@code _csrf_header} and
     * {@code _csrf_parameter} — Spring Security's convention for server-rendered pages —
     * or nothing when the request carries no token.
     *
     * <p>The page needs no wiring for them to matter: the SPA's event bus sends the token
     * in that header on every unsafe request, and the SSR script adds it as a hidden field
     * to every POST form, so a plain form submit passes the same check.
     *
     * <p>Read by reflection, not through Spring Security's {@code CsrfToken} type: the core
     * does not depend on Spring Security, and an app without it simply has no such
     * attribute. Reading the token is also what makes a deferred one real.
     */
    static String csrfMetaTags(RequestAttributes attrs) {
        if (attrs == null) return "";
        Object token = attrs.getAttribute(CSRF_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        if (token == null) return "";
        String value = invokeString(token, "getToken");
        if (value == null || value.isBlank()) return "";
        String header = invokeString(token, "getHeaderName");
        String parameter = invokeString(token, "getParameterName");
        return "<meta name=\"_csrf\" content=\"" + escapeAttr(value) + "\">"
                + (header == null ? "" : "<meta name=\"_csrf_header\" content=\"" + escapeAttr(header) + "\">")
                + (parameter == null ? "" : "<meta name=\"_csrf_parameter\" content=\"" + escapeAttr(parameter) + "\">");
    }

    /**
     * Calls a public no-argument method through a public type that declares it. Spring
     * Security hands out its token as a private class implementing the public
     * {@code CsrfToken} interface, and a method looked up on the private class itself
     * cannot be invoked from here.
     */
    private static String invokeString(Object target, String method) {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            for (Class<?> candidate : publicTypes(type)) {
                try {
                    Object result = candidate.getMethod(method).invoke(target);
                    return result instanceof String s ? s : null;
                } catch (ReflectiveOperationException | RuntimeException e) {
                    // not declared here, or not callable through this type; try the next
                }
            }
        }
        return null;
    }

    private static List<Class<?>> publicTypes(Class<?> type) {
        var types = new ArrayList<Class<?>>();
        if (Modifier.isPublic(type.getModifiers())) types.add(type);
        for (Class<?> i : type.getInterfaces()) {
            if (Modifier.isPublic(i.getModifiers())) types.add(i);
        }
        return types;
    }

    /** The servlet context path of the current request, {@code ""} at the root or outside a request. */
    private static String currentContextPath() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes servlet) {
            return servlet.getRequest().getContextPath();
        }
        return "";
    }

    /**
     * Reads {@link #EXTRA_HEAD_ATTRIBUTE} off the current request. Returns
     * the verbatim HTML to splice into {@code <head>}, or {@code ""} when
     * unset / blank.
     */
    private static String currentExtraHead() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs == null) return "";
        Object value = attrs.getAttribute(EXTRA_HEAD_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        if (value instanceof String s && !s.isBlank()) return s;
        return "";
    }

    /**
     * Reads {@link #THEME_ATTRIBUTE} off the current request. Returns one of
     * the known theme ids, defaulting to {@code light} when unset or unknown.
     */
    private static String currentTheme() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs == null) return null;
        return attrs.getAttribute(THEME_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST) instanceof String s ? s : null;
    }

    /** Kept for callers; the rule itself lives in {@link SuiHtmlDocument}. */
    static String themeStylesheets(String theme) {
        return SuiHtmlDocument.themeStylesheets(theme);
    }

    private static String escapeAttr(String s) {
        return s.replace("&", "&amp;").replace("\"", "&quot;");
    }

}
