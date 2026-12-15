package ai.mindconnect.ui.stateful;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The forms of one page: which form a render showed where, so a listener's
 * {@code FORM.submit(e)} finds its own, and the input each keeps between
 * events ({@link FormState}), stored next to the model under the form's id.
 * Input of a form the last render no longer showed is dropped.
 */
final class PageForms {

    /** A form one render showed: its page-wide id, the part's id prefix, its binding. */
    record RenderedForm(String scope, String formId, FormBinding<?> binding) {
    }

    private final Map<String, FormState> pending;
    private List<RenderedForm> rendered = List.of();
    private List<RenderedForm> rendering;

    PageForms(Map<String, FormState> pending) {
        this.pending = pending == null ? new LinkedHashMap<>() : new LinkedHashMap<>(pending);
    }

    PageForms() {
        this(null);
    }

    /** What is stored: the input of every form that keeps some. */
    Map<String, FormState> pending() {
        pending.values().removeIf(FormState::isEmpty);
        return pending;
    }

    void startRender() {
        rendering = new ArrayList<>();
    }

    void rendered(String scope, String formId, FormBinding<?> binding) {
        rendering.add(new RenderedForm(scope, formId, binding));
    }

    void endRender() {
        rendered = List.copyOf(rendering);
        rendering = null;
        Set<String> shown = new HashSet<>();
        rendered.forEach(form -> shown.add(form.formId()));
        pending.keySet().retainAll(shown);
    }

    /**
     * The input form {@code formId} shows over a bean whose fingerprint is
     * {@code basis}: what it keeps, unless the bean was changed by something
     * else since — then nothing, and the form shows the bean.
     */
    FormState shown(String formId, String basis) {
        FormState state = pending.get(formId);
        if (state == null) return null;
        if (state.basis() == null) {
            state.basis(basis);
        } else if (!state.basis().equals(basis)) {
            pending.remove(formId);
            return null;
        }
        return state;
    }

    /** The input form {@code formId} keeps, made when it has none; its fingerprint is taken at the next render. */
    FormState pendingFor(String formId) {
        FormState state = pending.computeIfAbsent(formId, id -> new FormState());
        state.basis(null);
        return state;
    }

    /** The input form {@code formId} keeps, or {@code null}. */
    FormState kept(String formId) {
        return pending.get(formId);
    }

    /** Forgets what the forms under {@code prefix} keep — a dialog opened afresh shows its new model. */
    void dropUnder(String prefix) {
        pending.keySet().removeIf(formId -> formId.startsWith(prefix + SuiStatefulPart.ID_SEPARATOR));
    }

    void drop(String formId) {
        pending.remove(formId);
    }

    /** The id of the form with {@code binding} that the last render showed in the part with id prefix {@code scope}. */
    String formIdOf(String scope, FormBinding<?> binding) {
        List<RenderedForm> candidates = rendered.stream()
                .filter(form -> form.scope().equals(scope) && form.binding() == binding).toList();
        if (candidates.size() == 1) return candidates.get(0).formId();
        String where = scope.isEmpty() ? "the view" : "\"" + scope + "\"";
        if (candidates.isEmpty()) {
            throw new IllegalStateException("no form with this binding was rendered in " + where
                    + " — read a form from a listener of the part that renders it, or a child's with e.child(name)");
        }
        throw new IllegalStateException("two forms with this binding in " + where + " ("
                + candidates.stream().map(RenderedForm::formId).toList() + "): give them separate bindings");
    }
}
