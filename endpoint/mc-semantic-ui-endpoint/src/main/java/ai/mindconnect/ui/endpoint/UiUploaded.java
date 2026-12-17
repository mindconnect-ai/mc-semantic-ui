package ai.mindconnect.ui.endpoint;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A {@link UiUploadedFile} parameter, or a {@code List} of them, that takes
 * only the files of one form field, or that must not be empty. Without the
 * annotation the parameter gets every file of the upload.
 *
 * <p>Not {@code @UiUpload}: that is the upload field of the UI model, and a
 * class that builds pages and answers calls imports both packages.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface UiUploaded {

    /** The form field the files came in; empty for the files of every field. */
    String value() default "";

    /** A call without such a file is refused as {@link UiResponse#invalid}. */
    boolean required() default false;
}
