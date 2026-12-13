package ai.mindconnect.ui.stateful.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileViewStateStoreTest extends ViewStateStoreContract {

    @TempDir
    Path temp;
    Path directory;

    @Override
    protected ViewStateStore newStore() {
        directory = temp.resolve("store");
        return new FileViewStateStore(directory);
    }

    @Override
    protected ViewStateStore reopenedStore() {
        return new FileViewStateStore(directory);
    }

    @Test
    void oneFilePerInstanceAndNoTemporaryFileLeft() throws IOException {
        store.insert(instance("id-1"));
        store.insert(instance("id-2"));
        try (var files = Files.list(directory)) {
            assertThat(files.map(f -> f.getFileName().toString())).containsExactlyInAnyOrder("id-1.json", "id-2.json");
        }
    }

    @Test
    void anUnreadableFileIsSkippedAndCountsAsGone() throws IOException {
        store.insert(instance("good"));
        Files.writeString(directory.resolve("broken.json"), "{\"id\":\"broken\",\"rou");
        Files.writeString(directory.resolve("other.json"), "{\"id\":\"someone-else\"}");

        ViewStateStore reopened = new FileViewStateStore(directory);
        assertThat(reopened.load("good")).isPresent();
        assertThat(reopened.load("broken")).isEmpty();
        assertThat(reopened.load("other")).isEmpty();
        assertThat(reopened.expireIdle(T0.plusSeconds(3600))).isEqualTo(1);
    }

    @Test
    void aFileThatBreaksWhileTheStoreRunsCountsAsGone() throws IOException {
        store.insert(instance("id-1"));
        Files.writeString(directory.resolve("id-1.json"), "not json");
        assertThat(store.load("id-1")).isEmpty();
        assertThat(store.trimOwner("alice", 0)).isZero();
    }

    @Test
    void aTemporaryFileLeftByACrashIsRemovedAtStart() throws IOException {
        store.insert(instance("id-1"));
        Path leftover = Files.writeString(directory.resolve("id-1.123.tmp"), "{\"id\":\"id-1\"");
        ViewStateStore reopened = new FileViewStateStore(directory);
        assertThat(leftover).doesNotExist();
        assertThat(reopened.load("id-1")).isPresent();
    }

    @Test
    void anIdThatCouldNameAnotherPathIsNoInstance() throws IOException {
        Path outside = Files.writeString(temp.resolve("outside.json"), "{}");
        for (String id : new String[]{"../outside", "..", "a/b", "a\\b", "", "x.json", "/etc/passwd", "%2e%2e"}) {
            assertThat(store.load(id)).as(id).isEmpty();
            store.touch(id, T0);
            store.delete(id);
            assertThatThrownBy(() -> store.insert(instance(id))).as(id).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> store.update(instance(id), 1)).as(id).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(store.load(null)).isEmpty();
        assertThat(outside).exists();
    }
}
