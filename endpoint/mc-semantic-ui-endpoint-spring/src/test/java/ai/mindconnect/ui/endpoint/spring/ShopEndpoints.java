package ai.mindconnect.ui.endpoint.spring;

import ai.mindconnect.ui.endpoint.UiEndpointBinding;
import ai.mindconnect.ui.endpoint.UiEndpoints;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;

/** Stands in for an annotated class and the binding the processor writes for it. */
public class ShopEndpoints {

    public static final class Binding implements UiEndpointBinding<ShopEndpoints> {

        @Override
        public Class<ShopEndpoints> type() {
            return ShopEndpoints.class;
        }

        @Override
        public UiEndpoints endpoints(ShopEndpoints target) {
            return router -> router.handle(UiRoute.get("/shop/home"), r -> UiResponse.text("/shop/home"));
        }
    }
}
