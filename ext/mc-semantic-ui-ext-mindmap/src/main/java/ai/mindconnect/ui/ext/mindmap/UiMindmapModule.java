package ai.mindconnect.ui.ext.mindmap;

import com.fasterxml.jackson.databind.jsontype.NamedType;
import com.fasterxml.jackson.databind.module.SimpleModule;

/**
 * Teaches an {@code ObjectMapper} the two node types of this extension:
 * {@code mindmap} and {@code mindmap-node}. Public no-arg constructor so
 * {@code ServiceLoader} can find it — see
 * {@code META-INF/services/com.fasterxml.jackson.databind.Module}.
 *
 * <p>Spring consumers get it from {@link UiMindmapAutoConfiguration}; plain-Java
 * ones call {@code mapper.findAndRegisterModules()} or register it directly.
 */
public class UiMindmapModule extends SimpleModule {

    public UiMindmapModule() {
        super("UiMindmapModule");
        registerSubtypes(
                new NamedType(UiMindmap.class, "mindmap"),
                new NamedType(UiMindmapNode.class, "mindmap-node"));
    }
}
