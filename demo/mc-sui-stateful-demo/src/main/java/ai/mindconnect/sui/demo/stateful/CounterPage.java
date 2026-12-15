package ai.mindconnect.sui.demo.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiLink;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;

/**
 * The smallest possible stateful page. Open two tabs: each has its own count.
 * Below it, one {@link Counter} component mounted twice, each with its own part of the model.
 */
@SuiRoute("/counter")
public class CounterPage extends SuiView<CounterPage.Model> {

    public static class Model {
        int count;
        Counter.Model apples = new Counter.Model("Apples");
        Counter.Model pears = new Counter.Model("Pears");
    }

    private final Counter counter = new Counter();

    @Override
    protected Model initialModel(RouteParams params) {
        Model model = new Model();
        model.count = params.queryInt("start", 0);
        return model;
    }

    @Override
    protected UiNode render(Model model) {
        title("Counter · stateful demo");
        return UiStack.of(
                UiText.of("Clicked " + model.count + " time" + (model.count == 1 ? "" : "s")),
                UiStack.of(
                        on(UiAction.primary("+1")).click(e -> model.count++),
                        on(UiAction.secondary("−1")).click(e -> model.count--),
                        on(UiAction.danger("Reset").confirm("Back to zero?")).click(e -> {
                            model.count = 0;
                            toast("Reset.");
                        })).direction(UiStack.Direction.HORIZONTAL),
                counter.of(model.apples),
                counter.of(model.pears),
                UiText.of("Reload the page: the count survives. Open the same address in a second tab: "
                        + "it gets its own instance."),
                UiLink.of("back", "/products", "← Products"));
    }
}
