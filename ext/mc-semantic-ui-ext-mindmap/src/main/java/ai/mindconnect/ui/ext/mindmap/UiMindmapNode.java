package ai.mindconnect.ui.ext.mindmap;

import ai.mindconnect.ui.html.CssColor;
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
 * One node of a {@link UiMindmap}, with its branches inside it. {@code title}
 * (inherited) is what it says; the rest is optional. A node reacts to clicks
 * like any node — set {@link #onClick(UiTrigger)} to open its detail, say —
 * and is dragged, with everything under it, unless {@link #locked}.
 */
@JsonTypeName("mindmap-node")
@Data
@EqualsAndHashCode(callSuper = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class UiMindmapNode extends UiNode {

    /** A line under the title. Plain text. */
    private String description;
    /** Short trailing marker beside the title — a count, a state, an initial. */
    private String badge;
    /** Small labels under the title. */
    private List<String> tags;
    /** Accent colour (any CSS colour) drawn along the node's left edge. */
    private String color;
    /** The nodes under this one, top to bottom. */
    private List<UiMindmapNode> children;
    /** When true the branch starts folded: its children are there but not shown. */
    private boolean collapsed;
    /** When true the node stays where it is; it cannot be dragged. Other nodes can still be dropped on it. */
    private boolean locked;
    /**
     * In a balanced map, which side of the node in the middle this branch
     * stands on. Read for the children of a node at the top only; null lets
     * the map share them out.
     */
    private Side side;
    /**
     * What opens this node's details. A node that has it carries a "…"
     * button, and a right click on the node does the same — so that a plain
     * click can select a node, as an editor needs it to.
     */
    private UiTrigger onDetails;

    public enum Side {
        LEFT, RIGHT
    }

    public static UiMindmapNode of(String id, String title, UiMindmapNode... children) {
        var n = new UiMindmapNode();
        n.setId(id);
        n.setTitle(title);
        if (children.length > 0) n.children = new ArrayList<>(List.of(children));
        return n;
    }

    /** {@link #color} if it is plain colour syntax, else null — what the templates write into the style attribute. */
    @JsonIgnore
    public String getAccentColor() {
        return CssColor.orNull(color);
    }

    /** Whether there is anything to fold: what decides if the node gets a toggle. */
    @JsonIgnore
    public boolean isBranch() {
        return children != null && !children.isEmpty();
    }

    /** How many nodes stand directly under this one — what the toggle shows. */
    @JsonIgnore
    public int getChildCount() {
        return children == null ? 0 : children.size();
    }

    public UiMindmapNode child(UiMindmapNode child) {
        if (children == null) children = new ArrayList<>();
        children.add(child);
        return this;
    }

    public UiMindmapNode description(String description) {
        this.description = description;
        return this;
    }

    public UiMindmapNode badge(String badge) {
        this.badge = badge;
        return this;
    }

    public UiMindmapNode tag(String tag) {
        if (tags == null) tags = new ArrayList<>();
        tags.add(tag);
        return this;
    }

    public UiMindmapNode color(String color) {
        this.color = color;
        return this;
    }

    public UiMindmapNode collapsed(boolean collapsed) {
        this.collapsed = collapsed;
        return this;
    }

    public UiMindmapNode side(Side side) {
        this.side = side;
        return this;
    }

    public UiMindmapNode locked(boolean locked) {
        this.locked = locked;
        return this;
    }

    public UiMindmapNode onDetails(UiTrigger trigger) {
        this.onDetails = trigger;
        return this;
    }

    public UiMindmapNode onClick(UiTrigger trigger) {
        setOnClick(trigger);
        return this;
    }
}
