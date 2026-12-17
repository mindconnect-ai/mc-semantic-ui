package ai.mindconnect.sui.demo.quarkus;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiUpload;

/** The demo's one page: a counter, a stream and an upload with options. */
final class DemoPage {

    private DemoPage() {
    }

    static UiPage of(int count) {
        return UiPage.show(UiStack.of(
                UiText.of("title", "Semantic UI on Quarkus"),
                count(count),
                UiAction.primary("count-button", "Count").onClick(DemoRoutes.COUNT.trigger()),
                UiText.of("ticks", "No stream yet"),
                UiAction.secondary("tick-button", "Start stream").onClick(DemoRoutes.TICK.trigger()),
                UiForm.of("attach-options", "Upload options")
                        .field(UiField.bool("shout", "In capitals", false).asEditable())
                        .field(UiField.text("note", "Note", null).asEditable()),
                // The option form's values travel as form fields beside the file.
                UiUpload.of("attach-file", "Attach a file")
                        .onUpload(DemoRoutes.ATTACH.triggerFrom("attach-options")),
                UiText.of("attached", "Nothing uploaded yet")));
    }

    static UiText count(int count) {
        return UiText.of("count", "Clicked " + count + " time(s)");
    }
}
