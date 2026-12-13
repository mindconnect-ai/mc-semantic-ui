package ai.mindconnect.ui.stateful.store;

import ai.mindconnect.ui.stateful.StatefulException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * A {@link ViewStateStore} in a directory, one JSON file per instance
 * ({@code <id>.json}): the instances survive a restart. For a single node —
 * one store per directory, in one JVM. Several nodes on a shared directory
 * would each trust their own index and overwrite each other; a cluster wants
 * a database.
 *
 * <p>A file is written to a temporary file next to it and moved into place
 * atomically, so a reader sees the old or the new file, never half of one.
 * Writes of one instance are serialised by a lock, which makes
 * {@link #update} a correct compare-and-set within the JVM.
 *
 * <p>Owner, version and last touch of every instance are kept in memory, read
 * from the files once when the store is made. {@link #update},
 * {@link #expireIdle} and {@link #trimOwner} decide on that index and open
 * only the files they change; {@link #load} opens one file. A file that does
 * not parse is skipped with a warning and counts as gone. Temporary files a
 * crash left behind are removed at start.
 */
public class FileViewStateStore implements ViewStateStore {

    private static final System.Logger LOG = System.getLogger(FileViewStateStore.class.getName());
    /** Instance ids are URL-safe base64; anything else could name a path outside the directory. */
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    private static final String SUFFIX = ".json";
    private static final String TEMP_SUFFIX = ".tmp";
    private static final int LOCKS = 64;

    private final Path directory;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, IndexEntry> index = new ConcurrentHashMap<>();
    private final ReentrantLock[] locks = new ReentrantLock[LOCKS];

    private record IndexEntry(String owner, long version, Instant touchedAt) {
        static IndexEntry of(ViewInstance instance) {
            return new IndexEntry(instance.getOwner(), instance.getVersion(), instance.getTouchedAt());
        }
    }

    /** The file's content: {@link ViewInstance} with its instants as ISO-8601 text. */
    private record StoredInstance(String id, String route, String viewClass, String owner, long version,
                                  String stateJson, String pageJson, String pendingToastsJson,
                                  String createdAt, String touchedAt) {

        static StoredInstance of(ViewInstance v) {
            return new StoredInstance(v.getId(), v.getRoute(), v.getViewClass(), v.getOwner(), v.getVersion(),
                    v.getStateJson(), v.getPageJson(), v.getPendingToastsJson(),
                    text(v.getCreatedAt()), text(v.getTouchedAt()));
        }

        ViewInstance toInstance() {
            var v = new ViewInstance();
            v.setId(id);
            v.setRoute(route);
            v.setViewClass(viewClass);
            v.setOwner(owner);
            v.setVersion(version);
            v.setStateJson(stateJson);
            v.setPageJson(pageJson);
            v.setPendingToastsJson(pendingToastsJson);
            v.setCreatedAt(createdAt == null ? null : Instant.parse(createdAt));
            v.setTouchedAt(touchedAt == null ? null : Instant.parse(touchedAt));
            return v;
        }

        private static String text(Instant instant) {
            return instant == null ? null : instant.toString();
        }
    }

    /**
     * Opens the store on {@code directory}, creating it when missing, and
     * reads every instance file once to build the index.
     */
    public FileViewStateStore(Path directory) {
        this.directory = directory;
        for (int i = 0; i < LOCKS; i++) locks[i] = new ReentrantLock();
        try {
            Files.createDirectories(directory);
            try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
                for (Path file : files) {
                    String name = file.getFileName().toString();
                    if (name.endsWith(TEMP_SUFFIX)) {
                        Files.deleteIfExists(file);
                    } else if (name.endsWith(SUFFIX)) {
                        String id = name.substring(0, name.length() - SUFFIX.length());
                        if (isSafe(id)) read(id).ifPresent(instance -> index.put(id, IndexEntry.of(instance)));
                    }
                }
            }
        } catch (IOException e) {
            throw new StatefulException("cannot open the view state directory " + directory, e);
        }
    }

    @Override
    public Optional<ViewInstance> load(String id) {
        if (!isSafe(id) || !index.containsKey(id)) return Optional.empty();
        return read(id);
    }

    @Override
    public void insert(ViewInstance instance) {
        String id = requireSafe(instance.getId());
        locked(id, () -> {
            if (index.containsKey(id)) throw new IllegalStateException("view instance " + id + " exists already");
            write(instance);
            return null;
        });
    }

    @Override
    public void update(ViewInstance instance, long expectedVersion) {
        String id = requireSafe(instance.getId());
        locked(id, () -> {
            IndexEntry current = index.get(id);
            if (current == null || current.version() != expectedVersion) {
                throw new VersionConflictException(id, expectedVersion, current == null ? -1 : current.version());
            }
            write(instance);
            return null;
        });
    }

    @Override
    public void touch(String id, Instant at) {
        if (!isSafe(id)) return;
        locked(id, () -> {
            if (!index.containsKey(id)) return null;
            read(id).ifPresent(instance -> {
                instance.setTouchedAt(at);
                write(instance);
            });
            return null;
        });
    }

    @Override
    public void delete(String id) {
        if (!isSafe(id)) return;
        locked(id, () -> remove(id));
    }

    @Override
    public int expireIdle(Instant idleBefore) {
        int removed = 0;
        for (var entry : List.copyOf(index.entrySet())) {
            if (isIdle(entry.getValue(), idleBefore)) {
                String id = entry.getKey();
                // Touched or deleted since the index was looked at: the second look decides.
                boolean gone = locked(id, () -> isIdle(index.get(id), idleBefore) && remove(id));
                if (gone) removed++;
            }
        }
        return removed;
    }

    @Override
    public int trimOwner(String owner, int keep) {
        if (owner == null || keep < 0) return 0;
        List<Map.Entry<String, IndexEntry>> mine = new ArrayList<>();
        for (var entry : index.entrySet()) {
            if (owner.equals(entry.getValue().owner())) mine.add(entry);
        }
        mine.sort(Comparator.comparing((Map.Entry<String, IndexEntry> e) -> e.getValue().touchedAt(),
                Comparator.nullsFirst(Comparator.naturalOrder())).reversed());
        int removed = 0;
        for (int i = keep; i < mine.size(); i++) {
            String id = mine.get(i).getKey();
            if (locked(id, () -> remove(id))) removed++;
        }
        return removed;
    }

    private static boolean isIdle(IndexEntry entry, Instant idleBefore) {
        return entry != null && entry.touchedAt() != null && entry.touchedAt().isBefore(idleBefore);
    }

    // ── files ──────────────────────────────────────────────────────────────

    private Path fileOf(String id) {
        return directory.resolve(id + SUFFIX);
    }

    /** The instance in the file; a file that does not parse is forgotten with one warning. */
    private Optional<ViewInstance> read(String id) {
        Path file = fileOf(id);
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (NoSuchFileException gone) {
            return Optional.empty();
        } catch (IOException e) {
            throw new StatefulException("cannot read view instance file " + file, e);
        }
        try {
            ViewInstance instance = mapper.readValue(bytes, StoredInstance.class).toInstance();
            if (!id.equals(instance.getId())) throw new IOException("the file holds instance " + instance.getId());
            return Optional.of(instance);
        } catch (IOException | RuntimeException unreadable) {
            LOG.log(System.Logger.Level.WARNING, "skipping unreadable view instance file " + file + ": "
                    + unreadable.getMessage());
            index.remove(id);
            return Optional.empty();
        }
    }

    /** Writes the file and the index; called under the instance's lock. */
    private void write(ViewInstance instance) {
        String id = instance.getId();
        Path temp = null;
        try {
            temp = Files.createTempFile(directory, id + ".", TEMP_SUFFIX);
            Files.write(temp, mapper.writeValueAsBytes(StoredInstance.of(instance)));
            Files.move(temp, fileOf(id), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            index.put(id, IndexEntry.of(instance));
        } catch (IOException e) {
            try {
                if (temp != null) Files.deleteIfExists(temp);
            } catch (IOException ignored) {
                // the next start removes it
            }
            throw new StatefulException("cannot write view instance " + id + " to " + directory, e);
        }
    }

    /** Drops the instance; called under its lock. Whether there was one. */
    private boolean remove(String id) {
        boolean known = index.remove(id) != null;
        try {
            Files.deleteIfExists(fileOf(id));
        } catch (IOException e) {
            throw new StatefulException("cannot delete view instance " + id + " from " + directory, e);
        }
        return known;
    }

    private <T> T locked(String id, Supplier<T> action) {
        ReentrantLock lock = locks[Math.floorMod(id.hashCode(), LOCKS)];
        lock.lock();
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }

    private static boolean isSafe(String id) {
        return id != null && SAFE_ID.matcher(id).matches();
    }

    private static String requireSafe(String id) {
        if (!isSafe(id)) throw new IllegalArgumentException("not a view instance id: " + id);
        return id;
    }
}
