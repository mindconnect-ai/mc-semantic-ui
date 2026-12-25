package ai.mindconnect.ui.ext.mindmap;

import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiTrigger;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.ArrayList;
import java.util.List;

/**
 * A mindmap: a tree drawn sideways. Each node stands left of its branches,
 * joined to them by lines, so a whole structure — the features of a product,
 * the parts of a plan — is seen at once, and a branch nobody is looking at is
 * folded away.
 *
 * <p>Nodes are full nodes ({@code mindmap-node}) with ids of their own and
 * their children inside them, so a patch can {@code REPLACE} one branch or
 * swap the whole map, the same way a tree row is addressed.
 *
 * <p>In the browser two things happen that a page cannot do by itself:
 *
 * <ul>
 * <li><b>A branch folds.</b> The toggle on a node that has children hides them
 *     and shows them again. The map remembers what was folded for as long as
 *     the tab lives, so a map the server draws again comes back as it was
 *     left; {@link #onToggle} tells the server too, for one that wants to
 *     keep it longer. Its URL may carry {@code {node}} and {@code {collapsed}}
 *     ({@code true} or {@code false}).
 * <li><b>A branch moves.</b> A node is dragged with everything under it: onto
 *     another node, where it becomes that node's last child; onto the upper or
 *     lower edge of one, where it takes the place before or after it; onto
 *     the map itself, where it stands at the top. Never into its own branch.
 *     The map tells the server through {@link #onMove}: the placeholders
 *     {@code {node}}, {@code {from}}, {@code {to}} and {@code {index}} in its
 *     URL are filled with the node's id, the parent it left, the parent it
 *     landed under (both empty for the top) and its position among that
 *     parent's children, zero-based. The node moves in the page at once;
 *     whatever the server answers — a patch, a re-rendered map, a toast —
 *     settles it.
 * </ul>
 *
 * <p>{@link Layout#BALANCED} puts a node at the top in the middle and its
 * branches to both sides; {@code {side}} in the move trigger then says which
 * side a node landed on ({@code left}, {@code right}, or empty below the
 * first level).
 *
 * <pre>{@code
 * UiMindmap.of("features",
 *         UiMindmapNode.of("shop", "Shop",
 *                 UiMindmapNode.of("cart", "Cart").badge("3"),
 *                 UiMindmapNode.of("checkout", "Checkout",
 *                         UiMindmapNode.of("pay", "Payment"),
 *                         UiMindmapNode.of("ship", "Shipping")).collapsed(true)))
 *     .onMove(UiTrigger.api("POST", "/features/move?node={node}&to={to}&index={index}"));
 * }</pre>
 */
@JsonTypeName("mindmap")
@Data
@EqualsAndHashCode(callSuper = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class UiMindmap extends UiNode {

    /** The nodes at the top, each with its branches inside. Usually one. */
    private List<UiMindmapNode> nodes;
    /**
     * Fired when a node has been dropped somewhere else. Its URL may carry
     * {@code {node}}, {@code {from}}, {@code {to}} and {@code {index}}.
     */
    private UiTrigger onMove;
    /**
     * Fired when a branch was folded or opened. Its URL may carry
     * {@code {node}} and {@code {collapsed}}. Optional: the map remembers the
     * fold for the life of the tab without it.
     */
    private UiTrigger onToggle;
    /**
     * Fired when a node typed into the map is confirmed — Tab adds one under
     * the selected node, Enter one after it. The URL's {@code {title}},
     * {@code {to}} (the parent's id, empty for the top), {@code {index}} and
     * {@code {side}} are filled in. Without it nothing can be added.
     */
    private UiTrigger onAdd;
    /**
     * Fired when a node's title was changed in place (F2 or a double click):
     * {@code {node}} and {@code {title}} are filled in. Without it titles are
     * not edited in the map.
     */
    private UiTrigger onRename;
    /** When true nothing can be dragged; branches still fold. */
    private boolean readOnly;
    /**
     * How the map is laid out; null is {@link Layout#RIGHT}.
     */
    private Layout layout;

    /** Where the branches of a node at the top go. */
    public enum Layout {
        /** The node at the left, everything growing to the right of it. */
        RIGHT,
        /**
         * The node in the middle, its branches to both sides — the picture
         * people mean by a mindmap. A child says its side with
         * {@link UiMindmapNode#side}; those that do not are shared out, the
         * first half to the right and the rest to the left.
         */
        BALANCED
    }

    /**
     * A node at the top with its children shared out to its two sides: what
     * the template of a balanced map draws. Among a node's children the right
     * ones count first, then the left ones — the order {@code {index}} of a
     * move is counted in.
     */
    public record Center(UiMindmapNode node, List<UiMindmapNode> left, List<UiMindmapNode> right) { }

    @JsonIgnore
    public boolean isBalanced() {
        return layout == Layout.BALANCED;
    }

    /** The nodes at the top as {@link Center}s; what a balanced map is drawn from. */
    @JsonIgnore
    public List<Center> getCenters() {
        List<Center> centers = new ArrayList<>();
        for (UiMindmapNode node : nodes == null ? List.<UiMindmapNode>of() : nodes) {
            List<UiMindmapNode> children = node.getChildren() == null ? List.of() : node.getChildren();
            long undecided = children.stream().filter(child -> child.getSide() == null).count();
            long toTheRight = (undecided + 1) / 2;
            List<UiMindmapNode> left = new ArrayList<>();
            List<UiMindmapNode> right = new ArrayList<>();
            long seen = 0;
            for (UiMindmapNode child : children) {
                UiMindmapNode.Side side = child.getSide();
                if (side == null) side = seen++ < toTheRight ? UiMindmapNode.Side.RIGHT : UiMindmapNode.Side.LEFT;
                (side == UiMindmapNode.Side.LEFT ? left : right).add(child);
            }
            centers.add(new Center(node, left, right));
        }
        return centers;
    }

    public static UiMindmap of(String id, UiMindmapNode... nodes) {
        var m = new UiMindmap();
        m.setId(id);
        m.nodes = new ArrayList<>(List.of(nodes));
        return m;
    }

    public UiMindmap node(UiMindmapNode node) {
        if (nodes == null) nodes = new ArrayList<>();
        nodes.add(node);
        return this;
    }

    public UiMindmap onMove(UiTrigger trigger) {
        this.onMove = trigger;
        return this;
    }

    public UiMindmap onToggle(UiTrigger trigger) {
        this.onToggle = trigger;
        return this;
    }

    public UiMindmap onAdd(UiTrigger trigger) {
        this.onAdd = trigger;
        return this;
    }

    public UiMindmap onRename(UiTrigger trigger) {
        this.onRename = trigger;
        return this;
    }

    public UiMindmap layout(Layout layout) {
        this.layout = layout;
        return this;
    }

    /** The node in the middle, its branches to both sides. */
    public UiMindmap balanced() {
        return layout(Layout.BALANCED);
    }

    public UiMindmap readOnly(boolean readOnly) {
        this.readOnly = readOnly;
        return this;
    }
}
