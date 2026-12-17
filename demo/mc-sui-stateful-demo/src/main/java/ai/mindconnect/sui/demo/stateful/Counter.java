package ai.mindconnect.sui.demo.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.stateful.SuiComponent;

/** A labelled count with a +1 button: the smallest component, mounted twice on the counter page. */
public class Counter extends SuiComponent<Counter.Model> {

    public static class Model {
        String label;
        int count;

        Model() {
        }

        Model(String label) {
            this.label = label;
        }
    }

    @Override
    protected UiNode render(Model model) {
        return UiStack.of(
                UiText.of(model.label + ": " + model.count),
                on(UiAction.secondary("+1")).click(e -> model.count++)).direction(UiStack.Direction.HORIZONTAL);
    }
}
