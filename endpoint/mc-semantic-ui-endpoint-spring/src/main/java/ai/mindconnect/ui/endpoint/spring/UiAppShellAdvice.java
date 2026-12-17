package ai.mindconnect.ui.endpoint.spring;

import ai.mindconnect.ui.endpoint.UiAppShell;
import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.model.UiPage;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.util.List;
import java.util.function.Supplier;

/**
 * The {@link UiAppShell} for the application's annotated controllers, as the
 * router has it for its routes: a {@code GET} that a controller method answers
 * with a {@link UiPage} is answered with the shell instead when the caller
 * prefers HTML. So a screen still served by a controller has one address too.
 * Without a shell it does nothing. Declared by the auto-configuration.
 */
@ControllerAdvice
public final class UiAppShellAdvice implements ResponseBodyAdvice<Object>, Ordered {

    private final Supplier<UiAppShell> shell;
    private final List<UiRequestCustomizer> customizers;
    private final ObjectMapper mapper;
    private final Supplier<List<HttpMessageConverter<?>>> converters;

    /**
     * @param shell      the application's shell, or a supplier of null when it has none
     * @param converters write what the shell answers, as the router function's own do
     */
    public UiAppShellAdvice(Supplier<UiAppShell> shell, List<UiRequestCustomizer> customizers, ObjectMapper mapper,
                            Supplier<List<HttpMessageConverter<?>>> converters) {
        this.shell = shell;
        this.customizers = customizers;
        this.mapper = mapper;
        this.converters = converters;
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> converterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (!(body instanceof UiPage page)) return body;
        UiAppShell found = shell.get();
        if (found == null || !(request instanceof ServletServerHttpRequest servletRequest)
                || !(response instanceof ServletServerHttpResponse servletResponse)) {
            return body;
        }
        HttpServletRequest http = servletRequest.getServletRequest();
        if (!"GET".equals(http.getMethod())) return body;
        try {
            String path = http.getRequestURI().substring(http.getContextPath().length());
            var builder = UiEndpointRouterFunction.caller(UiRequest.of(UiRoute.get(path.isEmpty() ? "/" : path)), http, mapper);
            for (UiRequestCustomizer customizer : customizers) {
                customizer.customize(http, builder);
            }
            UiRequest call = builder.build();
            if (!call.prefersHtml()) return body;
            UiResponse answer = found.answer(call, page);
            HttpServletResponse out = servletResponse.getServletResponse();
            List<HttpMessageConverter<?>> writers = converters.get();
            UiEndpointRouterFunction.write(ServerRequest.create(http, writers), answer).writeTo(http, out, () -> writers);
            return null;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("The app shell could not answer " + http.getRequestURI(), e);
        }
    }

    @Override
    public int getOrder() {
        // Last: whatever wraps the page first, the shell answers in its place.
        return Ordered.LOWEST_PRECEDENCE;
    }
}
