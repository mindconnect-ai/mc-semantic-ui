package ai.mindconnect.ui.endpoint;

/**
 * One file the user sent along with a request.
 *
 * @param field       name of the form field it came in
 * @param name        file name as the client gave it; never trust it as a path
 * @param contentType media type the client claimed, or null
 * @param size        length in bytes, or -1 when unknown
 * @param content     the bytes
 */
public record UiUploadedFile(String field, String name, String contentType, long size, UiContent content) {
}
