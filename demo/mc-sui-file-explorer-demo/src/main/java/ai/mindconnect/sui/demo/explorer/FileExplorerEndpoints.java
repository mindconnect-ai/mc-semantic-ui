package ai.mindconnect.sui.demo.explorer;

import ai.mindconnect.sui.demo.explorer.ui.ExplorerPage;
import ai.mindconnect.ui.endpoint.UiEndpoints;
import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiToast;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

import static ai.mindconnect.sui.demo.explorer.FileStorageService.parentOf;

/**
 * The file explorer's endpoints, written against Semantic UI's endpoint
 * framework rather than Spring MVC: no annotations, no {@code ResponseEntity},
 * no {@code MultipartFile}. Spring only finds this class as a bean; the
 * endpoint adapter mounts the routes.
 *
 * <p>The routes are constants because {@link ExplorerPage} builds its buttons
 * from them — the address a button calls and the address answered here are the
 * same object.
 */
@Component
@RequiredArgsConstructor
public class FileExplorerEndpoints implements UiEndpoints {

    public static final UiRoute INDEX    = UiRoute.get("/");
    public static final UiRoute LIST     = UiRoute.get("/files");
    public static final UiRoute UPLOAD   = UiRoute.post("/files/upload").upload();
    public static final UiRoute MKDIR    = UiRoute.post("/files/mkdir");
    public static final UiRoute DELETE   = UiRoute.post("/files/delete");
    public static final UiRoute DOWNLOAD = UiRoute.get("/files/download").download();

    private final FileStorageService storage;

    @Override
    public void register(UiRouter router) {
        router.handle(INDEX, request -> UiResponse.navigate(LIST.url()));
        router.handle(LIST, request -> UiResponse.page(folder(request.query("path", ""))));
        router.handle(UPLOAD, this::upload);
        router.handle(MKDIR, request -> mkdir(request.body(MkdirRequest.class)));
        router.handle(DELETE, this::delete);
        router.handle(DOWNLOAD, request ->
                UiResponse.file(storage.fileForDownload(request.query("path")), null));
    }

    private ai.mindconnect.ui.model.UiPage folder(String path) {
        return new ExplorerPage(path, storage.list(path)).render();
    }

    /** Stores the uploaded files in {@code path}; re-renders that folder with a toast. */
    private UiResponse upload(UiRequest request) throws Exception {
        String path = request.query("path", "");
        int count = 0;
        for (var file : request.uploads()) {
            if (file.size() == 0) continue;
            try (var in = file.content().open()) {
                storage.store(path, file.name(), in);
            }
            count++;
        }
        return UiResponse.page(folder(path)
                .toast(UiToast.success(count == 1 ? "1 file uploaded." : count + " files uploaded.")));
    }

    /**
     * Creates a sub-folder. On an invalid name it answers with a
     * {@link UiPatch} that re-renders just the form with a field-level
     * validation error (and the value the user typed) — the server-driven
     * validation flow; a valid name re-renders the whole folder.
     */
    private UiResponse mkdir(MkdirRequest body) {
        String path = body.path() == null ? "" : body.path();
        String name = body.name() == null ? "" : body.name().strip();
        String error = validateFolderName(path, name);
        if (error != null) {
            UiForm form = new ExplorerPage(path, List.of()).newFolderForm(name, error);
            return UiResponse.patch(UiPatch.of().patch(UiPatch.Operation.replace("mkdir-form", form)));
        }
        storage.mkdir(path, name);
        return UiResponse.page(folder(path).toast(UiToast.success("Folder “" + name + "” created.")));
    }

    /** Returns a validation message for a proposed folder name, or null if it's OK. */
    private String validateFolderName(String path, String name) {
        if (name.isBlank()) return "Please enter a folder name.";
        if (name.contains("/") || name.contains("\\") || name.equals(".") || name.equals("..")) {
            return "The name contains invalid characters.";
        }
        if (storage.exists(path, name)) {
            return "A file or folder named “" + name + "” already exists.";
        }
        return null;
    }

    /** Deletes the entry at {@code path}, then re-renders its parent folder. */
    private UiResponse delete(UiRequest request) {
        String path = request.query("path");
        storage.delete(path);
        return UiResponse.page(folder(parentOf(path)).toast(UiToast.info("Deleted.")));
    }

    /** Body of {@link #MKDIR}: the folder to create, and — from a hidden field — where. */
    public record MkdirRequest(String path, String name) {}
}
