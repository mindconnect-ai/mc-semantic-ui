package ai.mindconnect.ui.endpoint;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A parameter the host fills in for the call — the caller, a tenant, a
 * namespace. With a name it is {@link UiRequest#value(String, Class)}; without
 * one it is found by the parameter's type, {@link UiRequest#value(Class)}.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface UiValue {

    /** The name the host put the value under; empty to find it by the parameter's type. */
    String value() default "";
}
