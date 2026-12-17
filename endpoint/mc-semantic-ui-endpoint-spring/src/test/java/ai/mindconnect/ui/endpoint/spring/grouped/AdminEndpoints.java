package ai.mindconnect.ui.endpoint.spring.grouped;

import ai.mindconnect.ui.endpoint.UiEndpointBinding;
import ai.mindconnect.ui.endpoint.UiEndpoints;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;

/** Stands in for an annotated class and the binding the processor writes for it. */
public class AdminEndpoints {

    public static final class Binding implements UiEndpointBinding<AdminEndpoints> {

        @Override
        public Class<AdminEndpoints> type() {
            return AdminEndpoints.class;
        }

        @Override
        public UiEndpoints endpoints(AdminEndpoints target) {
            return router -> router.handle(UiRoute.get("/admin/home"), r -> UiResponse.text("/admin/home"));
        }
    }
}
