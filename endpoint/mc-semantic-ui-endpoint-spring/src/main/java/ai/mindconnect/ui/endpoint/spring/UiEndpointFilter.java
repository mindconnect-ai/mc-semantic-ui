package ai.mindconnect.ui.endpoint.spring;

import ai.mindconnect.ui.endpoint.UiFilter;

import java.util.Objects;
import java.util.function.Predicate;

/**
 * A filter around the routes of some {@code @UiEndpoint} classes only: the
 * layout of one part of the application, a check that one module needs. A
 * plain {@link UiFilter} bean runs around every call; a bean of this type
 * runs around the calls to the classes it picks, and the others never see it.
 *
 * <pre>{@code
 * @Bean
 * UiEndpointFilter adminShell(AdminLayout layout) {
 *     return UiEndpointFilter.inPackage("com.acme.admin", layout::wrap);
 * }
 * }</pre>
 *
 * <p>It reaches the annotated classes the auto-configuration binds. Routes
 * that come from a {@code UiEndpoints} bean have no class to pick by; give
 * those their filter where they are added, {@code router.add(endpoints, filter)}.
 */
public final class UiEndpointFilter {

    private final Predicate<Class<?>> applies;
    private final UiFilter filter;

    private UiEndpointFilter(Predicate<Class<?>> applies, UiFilter filter) {
        this.applies = Objects.requireNonNull(applies, "applies");
        this.filter = Objects.requireNonNull(filter, "filter");
    }

    /** {@code filter}, around the routes of every endpoint class that {@code applies} accepts. */
    public static UiEndpointFilter of(Predicate<Class<?>> applies, UiFilter filter) {
        return new UiEndpointFilter(applies, filter);
    }

    /** {@code filter}, around the routes of the endpoint classes in {@code packageName} and the packages below it. */
    public static UiEndpointFilter inPackage(String packageName, UiFilter filter) {
        return new UiEndpointFilter(type -> type.getPackageName().equals(packageName)
                || type.getPackageName().startsWith(packageName + "."), filter);
    }

    /** Whether the routes of this endpoint class get the filter. */
    public boolean appliesTo(Class<?> endpointType) {
        return applies.test(endpointType);
    }

    public UiFilter filter() {
        return filter;
    }
}
