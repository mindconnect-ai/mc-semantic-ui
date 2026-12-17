package ai.mindconnect.ui.stateful;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;

/**
 * Finds the {@code S} of a concrete {@code SuiView<S>} subclass, so the
 * engine can deserialise the state without asking the view to spell its
 * state type twice.
 */
final class StateTypes {

    private StateTypes() {
    }

    /** The resolved state type, or a helpful exception when it cannot be resolved. */
    static Type resolve(Class<?> viewClass) {
        return resolve(viewClass, SuiView.class);
    }

    /** The resolved {@code M} of {@code partClass extends base<M>}. */
    static Type resolve(Class<?> partClass, Class<?> base) {
        Class<?> viewClass = partClass;
        Class<?> c = partClass;
        while (c != null && c != Object.class) {
            Type generic = c.getGenericSuperclass();
            if (generic instanceof ParameterizedType p && p.getRawType() == base) {
                Type arg = p.getActualTypeArguments()[0];
                if (arg instanceof TypeVariable<?>) {
                    break;
                }
                return arg;
            }
            c = c.getSuperclass();
        }
        throw new IllegalArgumentException(viewClass.getName()
                + " must extend " + base.getSimpleName() + "<M> with a concrete M so its model can be (de)serialised");
    }
}
