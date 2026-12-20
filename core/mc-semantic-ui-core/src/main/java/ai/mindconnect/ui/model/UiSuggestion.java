package ai.mindconnect.ui.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

/**
 * One entry of the list a field offers when the user types its trigger —
 * a command behind {@code "/"}, a skill, a snippet. See
 * {@link UiField#suggest(String, java.util.List)}.
 *
 * <p>{@link #value} is what a pick writes into the field
 * ({@code "/compress"}); the list shows {@link #label} (the value when unset)
 * with {@link #description} as a second line. Entries that share a
 * {@link #group} stand together under that heading.
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class UiSuggestion {

    /** What a pick writes into the field, trigger included: {@code "/compress"}. */
    private String value;
    /** What the list shows. Null: the value. */
    private String label;
    /** One line under the label saying what the entry does. */
    private String description;
    /** The heading the entry stands under ({@code "Commands"}, {@code "Skills"}). Null: none. */
    private String group;

    public static UiSuggestion of(String value) {
        var s = new UiSuggestion();
        s.value = value;
        return s;
    }

    public static UiSuggestion of(String value, String description) {
        var s = of(value);
        s.description = description;
        return s;
    }

    public UiSuggestion label(String label) {
        this.label = label;
        return this;
    }

    public UiSuggestion description(String description) {
        this.description = description;
        return this;
    }

    public UiSuggestion group(String group) {
        this.group = group;
        return this;
    }
}
