package ai.mindconnect.sui.demo.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.stateful.SuiComponent;

/** A labelled count with a +1 button: the smallest component, used twice on the counter page. */
public class ClickCounter extends SuiComponent<ClickCounter.State> {

    public static class State {
        int count;
    }

    private final String label;

    public ClickCounter(String label) {
        this.label = label;
    }

    @Override
    protected UiNode render(State s) {
        return UiStack.of(id("root")).direction(UiStack.Direction.HORIZONTAL)
                .child(UiText.of(id("count"), label + ": " + s.count))
                .child(on(UiAction.secondary(id("inc"), "+1")).click(e -> s.count++));
    }
}
