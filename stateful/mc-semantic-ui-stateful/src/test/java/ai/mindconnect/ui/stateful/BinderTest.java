package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiActionMenu;
import ai.mindconnect.ui.model.UiColumn;
import ai.mindconnect.ui.model.UiDrawer;
import ai.mindconnect.ui.model.UiDrawerGroup;
import ai.mindconnect.ui.model.UiList;
import ai.mindconnect.ui.model.UiMenuItem;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiTable;
import ai.mindconnect.ui.model.UiText;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What {@code on(node)} writes onto the node types that carry their own trigger slots or children. */
class BinderTest {

    /** A view whose render is the function under test. */
    private static final class TestView extends SuiView<Object> {
        private final Function<TestView, UiNode> render;

        TestView(Function<TestView, UiNode> render) {
            this.render = render;
        }

        @Override
        protected Object initialModel(RouteParams params) {
            return new Object();
        }

        @Override
        protected UiNode render(Object state) {
            return render.apply(this);
        }

        <N extends UiNode> Binder<N> bindTo(N node) {
            return on(node);
        }
    }

    private static SuiView.Rendered render(Function<TestView, UiNode> render) {
        var view = new TestView(render);
        view.attach(new ViewContext("inst", "/v", SuiViewSettings.defaults(), null, null));
        return view.doRender(new Object());
    }

    private static final UiEventHandler NOTHING = e -> { };

    @Test
    void aDrawerBindsCloseAndStateChange() {
        UiDrawer drawer = UiDrawer.of("d", "Details", UiText.of("x", "body"));
        SuiView.Rendered r = render(v -> {
            v.bindTo(drawer).close(NOTHING);
            return v.bindTo(drawer).stateChange(NOTHING);
        });
        assertThat(drawer.getOnClose().getUrl()).isEqualTo("/sui/s/inst/d/close");
        assertThat(drawer.getOnStateChange().getUrl()).isEqualTo("/sui/s/inst/d/statechange?state={state}");
        assertThat(r.handler("d", "close")).isNotNull();
        assertThat(r.handler("d", "statechange")).isNotNull();
    }

    @Test
    void aDrawerGroupBindsActiveChange() {
        UiDrawerGroup group = UiDrawerGroup.of("g", UiDrawer.of("d1", "One", UiText.of("x", "a")));
        SuiView.Rendered r = render(v -> v.bindTo(group).activeChange(NOTHING));
        assertThat(group.getOnActiveChange().getUrl()).isEqualTo("/sui/s/inst/g/activechange?drawer={id}");
        assertThat(r.handler("g", "activechange")).isNotNull();
    }

    @Test
    void drawerEventsRefuseOtherNodes() {
        assertThatThrownBy(() -> render(v -> v.bindTo(UiText.of("t", "x")).close(NOTHING)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> render(v -> v.bindTo(UiText.of("t", "x")).activeChange(NOTHING)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anActionMenuAndItsItemsBindClicks() {
        UiMenuItem copy = UiMenuItem.of("copy", "Copy");
        SuiView.Rendered r = render(v -> {
            UiActionMenu menu = UiAction.menu("more", "More", UiMenuItem.heading("Edit"), v.bindTo(copy).click(NOTHING));
            return UiStack.of("root").child(menu);
        });
        assertThat(copy.getOnClick().getUrl()).isEqualTo("/sui/s/inst/copy/click");
        assertThat(r.handler("copy", "click")).isNotNull();
    }

    @Test
    void aNodeWithoutAnIdGetsOneFromItsLabelAndKind() {
        UiMenuItem heading = UiMenuItem.heading("Edit");
        SuiView.Rendered r = render(v -> UiStack.of("root").child(UiAction.menu("more", "More", v.bindTo(heading).click(NOTHING))));
        assertThat(heading.getId()).startsWith("edit-");
        assertThat(r.handler(heading.getId(), "click")).isNotNull();
    }

    @Test
    void aTableBindsSortWithTheColumnAndDirectionPlaceholders() {
        UiTable table = UiTable.of("t", "T").column(UiColumn.of("price", "Price").asSortable());
        SuiView.Rendered r = render(v -> v.bindTo(table).sort(NOTHING));
        assertThat(table.getSortTrigger().getUrl())
                .isEqualTo("/sui/s/inst/t/sort?sortColumn={column}&sortDirection={direction}");
        assertThat(table.getSortTrigger().getMethod()).isEqualTo("POST");
        assertThat(r.handler("t", "sort")).isNotNull();
        assertThatThrownBy(() -> render(v -> v.bindTo(UiText.of("x", "x")).sort(NOTHING)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aSortEventReadsColumnAndDirection() {
        var desc = new UiEvent("t", "sort", null, Map.of("sortColumn", "price", "sortDirection", "desc"), null, null);
        assertThat(desc.sortColumn()).isEqualTo("price");
        assertThat(desc.sortDirection()).isEqualTo(UiTable.SortDirection.DESC);
        var asc = new UiEvent("t", "sort", null, Map.of("sortColumn", "price", "sortDirection", "asc"), null, null);
        assertThat(asc.sortDirection()).isEqualTo(UiTable.SortDirection.ASC);
        var none = new UiEvent("t", "click", null, Map.of(), null, null);
        assertThat(none.sortColumn()).isNull();
        assertThat(none.sortDirection()).isNull();
    }

    @Test
    void aListItemBindsClicks() {
        UiList.Item item = UiList.Item.of("i1", "One");
        SuiView.Rendered r = render(v -> UiList.of("lst", "L").item(v.bindTo(item).click(NOTHING)));
        assertThat(item.getOnClick().getUrl()).isEqualTo("/sui/s/inst/i1/click");
        assertThat(r.handler("i1", "click")).isNotNull();
    }
}
