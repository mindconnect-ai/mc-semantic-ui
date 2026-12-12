package ai.mindconnect.ui.endpoint;

import ai.mindconnect.ui.model.UiPage;

/**
 * The document a browser gets when it loads the address of a page: the
 * application's single-page shell, which then fetches the same address as
 * JSON and shows the page itself. So one address serves a screen both ways,
 * and there is no second address for the data.
 *
 * <p>The router asks it when a {@code GET} is answered with a
 * {@link UiResponse.Page} and the caller {@link UiRequest#prefersHtml prefers
 * HTML}; it answers in the page's place, without the page's headers or
 * cookies. Whatever else a route answers — a file, JSON, a stream, a refusal
 * — goes out as it is. Without a shell a page is rendered on the server, where
 * the transport can, or sent as JSON. On Spring the same holds for a page an
 * annotated controller answers.
 *
 * <pre>{@code
 * router.shell((request, page) -> UiResponse.html(shellFor(request.host())));
 * }</pre>
 */
@FunctionalInterface
public interface UiAppShell {

    /**
     * The answer in the page's place, usually {@link UiResponse#html}; it may
     * depend on the request — the host, for a brand — and may use the page,
     * to seed the shell with it.
     */
    UiResponse answer(UiRequest request, UiPage page) throws Exception;
}
