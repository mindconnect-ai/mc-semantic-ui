package ai.mindconnect.sui.demo.explorer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The explorer through the whole stack: endpoints written without Spring,
 * mounted by the endpoint adapter, served by Spring MVC.
 */
@SpringBootTest
@AutoConfigureMockMvc
class FileExplorerEndpointsTest {

    @TempDir
    static Path root;

    @DynamicPropertySource
    static void sandbox(DynamicPropertyRegistry registry) {
        registry.add("explorer.root", () -> root.toString());
    }

    @Autowired
    MockMvc mvc;

    @Test
    void theLandingPageLeadsToTheListing() throws Exception {
        mvc.perform(get("/")).andExpect(status().isSeeOther()).andExpect(header().string("Location", "/files"));
    }

    @Test
    void listsAFolderAsHtmlForABrowserAndAsJsonForTheSpa() throws Exception {
        mvc.perform(get("/files").accept(MediaType.TEXT_HTML, MediaType.ALL))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("id=\"sui-root\"")));

        mvc.perform(get("/files").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("page"));
    }

    @Test
    void uploadsDownloadsAndDeletesAFile() throws Exception {
        mvc.perform(multipart("/files/upload").file(new MockMultipartFile("files", "note.txt", "text/plain", "hello".getBytes()))
                        .queryParam("path", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.toasts[0].message").value("1 file uploaded."));
        assertTrue(Files.exists(root.resolve("note.txt")));

        mvc.perform(get("/files/download").queryParam("path", "note.txt"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("attachment")))
                .andExpect(header().string("Content-Disposition", containsString("note.txt")))
                .andExpect(content().string("hello"));

        mvc.perform(post("/files/delete").queryParam("path", "note.txt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.toasts[0].message").value("Deleted."));
        assertFalse(Files.exists(root.resolve("note.txt")));
    }

    @Test
    void createsAFolderAndPatchesTheFormWhenTheNameIsTaken() throws Exception {
        String body = "{\"path\":\"\",\"name\":\"reports\"}";
        mvc.perform(post("/files/mkdir").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("page"));
        assertTrue(Files.isDirectory(root.resolve("reports")));

        mvc.perform(post("/files/mkdir").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.patches[0].targetId").value("mkdir-form"));
    }
}
