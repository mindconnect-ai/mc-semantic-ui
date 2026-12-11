package ai.mindconnect.ui.endpoint;

import java.io.IOException;
import java.io.InputStream;

/** Bytes that are read when somebody asks for them: an upload coming in, a file going out. */
@FunctionalInterface
public interface UiContent {

    /** Opens the bytes. The caller closes the stream. */
    InputStream open() throws IOException;
}
