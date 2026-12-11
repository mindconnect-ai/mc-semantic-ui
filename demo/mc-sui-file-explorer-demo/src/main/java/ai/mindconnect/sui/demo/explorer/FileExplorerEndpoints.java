package ai.mindconnect.sui.demo.explorer;

import ai.mindconnect.sui.demo.explorer.ui.ExplorerPage;
import ai.mindconnect.ui.endpoint.UiEndpoint;
import ai.mindconnect.ui.endpoint.UiGet;
import ai.mindconnect.ui.endpoint.UiPost;
import ai.mindconnect.ui.endpoint.UiQuery;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiUploadedFile;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiToast;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

import static ai.mindconnect.sui.demo.explorer.FileStorageService.parentOf;

/**
 * The file explorer's endpoints, written against Semantic UI's endpoint
 * framework rather than Spring MVC: no {@code ResponseEntity}, no
 * {@code MultipartFile}. Spring only finds this class as a bean; the endpoint
 * adapter mounts the routes.
 *
 * <p>The annotation processor writes {@code FileExplorerRoutes} from this
 * class. {@link ExplorerPage} builds its buttons from that — a button's
 * trigger and the method it calls come from the same declaration.
 */
@Component
@UiEndpoint
@RequiredArgsConstructor
public class FileExplorerEndpoints {

    private final FileStorageService storage;

    @UiGet
    UiResponse index() {
        return UiResponse.navigate(FileExplorerRoutes.LIST.url());
    }

    @UiGet("/files")
    UiPage list(@UiQuery String path) {
        return folder(path == null ? "" : path);
    }

    @UiGet(value = "/files/download", download = true)
    UiResponse download(@UiQuery String path) {
        return UiResponse.file(storage.fileForDownload(path), null);
    }

    private UiPage folder(String path) {
        return new ExplorerPage(path, storage.list(path)).render();
    }

    /** Stores the uploaded files in {@code path}; re-renders that folder with a toast. */
    @UiPost("/files/upload")
    UiPage upload(@UiQuery String path, List<UiUploadedFile> files) throws Exception {
        if (path == null) path = "";
        int count = 0;
        for (var file : files) {
            if (file.size() == 0) continue;
            try (var in = file.content().open()) {
                storage.store(path, file.name(), in);
            }
            count++;
        }
        return folder(path).toast(UiToast.success(count == 1 ? "1 file uploaded." : count + " files uploaded."));
    }

    /**
     * Creates a sub-folder. On an invalid name it answers with a
     * {@link UiPatch} that re-renders just the form with a field-level
     * validation error (and the value the user typed) — the server-driven
     * validation flow; a valid name re-renders the whole folder.
     */
    @UiPost("/files/mkdir")
    UiResponse mkdir(MkdirRequest body) {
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
    @UiPost("/files/delete")
    UiPage delete(@UiQuery String path) {
        storage.delete(path);
        return folder(parentOf(path)).toast(UiToast.info("Deleted."));
    }

    /** Body of {@link #mkdir}: the folder to create, and — from a hidden field — where. */
    public record MkdirRequest(String path, String name) {}
}
