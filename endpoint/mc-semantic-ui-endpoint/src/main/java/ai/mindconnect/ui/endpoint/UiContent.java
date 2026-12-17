package ai.mindconnect.ui.endpoint;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Bytes that are read when somebody asks for them: an upload coming in, a file going out. */
@FunctionalInterface
public interface UiContent {

    /** Opens the bytes. The caller closes the stream. */
    InputStream open() throws IOException;

    /** Copies the bytes to {@code out}, which stays open. */
    default void writeTo(OutputStream out) throws IOException {
        try (InputStream in = open()) {
            in.transferTo(out);
        }
    }

    /** Bytes that are made while they are sent: an archive, an export. */
    @FunctionalInterface
    interface Writer {

        /** Writes everything to {@code out} and leaves it open. */
        void write(OutputStream out) throws IOException;
    }

    /**
     * Content that is written rather than read. {@link #writeTo} hands the
     * stream straight to the writer; {@link #open} has to collect the bytes
     * in memory first.
     */
    static UiContent written(Writer writer) {
        return new UiContent() {
            @Override
            public InputStream open() throws IOException {
                var bytes = new java.io.ByteArrayOutputStream();
                writer.write(bytes);
                return new java.io.ByteArrayInputStream(bytes.toByteArray());
            }

            @Override
            public void writeTo(OutputStream out) throws IOException {
                writer.write(out);
            }
        };
    }
}
