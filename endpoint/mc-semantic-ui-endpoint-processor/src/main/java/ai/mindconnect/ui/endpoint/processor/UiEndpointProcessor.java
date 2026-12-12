package ai.mindconnect.ui.endpoint.processor;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.StandardLocation;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Writes two classes for every {@code @UiEndpoint} class. {@code AgentEndpoints}
 * gets {@code AgentRoutes} — its routes as constants and one typed trigger
 * method per route, with no reference to the annotated class, so code that
 * builds buttons need not depend on the endpoints — and {@code AgentBinding},
 * the router registration. What it writes is plain Java that calls the
 * annotated methods directly.
 *
 * <p>The annotations are known here by name only, so the processor has no
 * dependencies and can sit alone on the processor path.
 */
// Every annotation, so that it also runs when the last @UiEndpoint class of a module has just
// been deleted and the list of bindings has to shrink. It claims none of them.
@SupportedAnnotationTypes("*")
public final class UiEndpointProcessor extends AbstractProcessor {

    static final String API = "ai.mindconnect.ui.endpoint.";
    private static final String MODEL = "ai.mindconnect.ui.model.";
    private static final String SERVICES = "META-INF/services/" + API + "UiEndpointBinding";

    /** Annotation → the {@code UiRoute} factory of that verb. */
    private static final Map<String, String> VERBS = verbs();

    private static final Set<String> SCALARS = Set.of("java.lang.String", "java.lang.Integer", "java.lang.Long",
            "java.lang.Boolean", "java.util.UUID");

    /** A body read as whatever JSON holds: text, numbers, lists and maps. */
    private static final String OBJECT_MAP = "java.util.Map<java.lang.String,java.lang.Object>";

    /** What was sent as flat name/value pairs. */
    private static final String STRING_MAP = "java.util.Map<java.lang.String,java.lang.String>";

    /** Binding class → the annotated class it was written for. */
    private final Map<String, Element> bindings = new TreeMap<>();

    private static Map<String, String> verbs() {
        var verbs = new LinkedHashMap<String, String>();
        verbs.put(API + "UiGet", "get");
        verbs.put(API + "UiPost", "post");
        verbs.put(API + "UiPut", "put");
        verbs.put(API + "UiDelete", "delete");
        return verbs;
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        if (round.processingOver()) {
            writeServices();
            return false;
        }
        for (TypeElement annotation : annotations) {
            if (!annotation.getQualifiedName().contentEquals(API + "UiEndpoint")) continue;
            for (Element element : round.getElementsAnnotatedWith(annotation)) {
                if (element instanceof TypeElement type) generate(type);
            }
        }
        return false;
    }

    // ---- reading the annotated class ----

    private enum Kind { PATH, QUERY, HEADER, VALUE, REQUEST, SESSION, USER, LOCALE, UPLOAD, UPLOADS, FORM, BODY }

    /**
     * One parameter of an endpoint method.
     *
     * @param name     the parameter's name in the source
     * @param key      the name it is read under: in the path, the query string, the headers, the
     *                 host's values or the upload's form fields
     * @param required a call without it is refused
     * @param fallback what a query value is read from when it is absent, or null
     */
    private record Param(Kind kind, String name, String key, TypeMirror type, boolean required, String fallback) {

        Param(Kind kind, String name, String key, TypeMirror type) {
            this(kind, name, key, type, false, null);
        }
    }

    /** @param others the paths after the first, answered by the same method; the routes class names none of them */
    private record Route(ExecutableElement method, String constant, String factory, String path, List<String> others,
                         List<String> placeholders, List<Param> params, String wrap, String behavior) {

        List<String> paths() {
            var all = new ArrayList<String>(List.of(path));
            all.addAll(others);
            return all;
        }

        boolean hasPayload() {
            return params.stream().anyMatch(p -> p.kind == Kind.BODY || p.kind == Kind.FORM);
        }

        Param path(String key) {
            return params.stream().filter(p -> p.kind == Kind.PATH && p.key.equals(key)).findFirst().orElseThrow();
        }
    }

    private void generate(TypeElement type) {
        if (!type.getTypeParameters().isEmpty()) {
            error(type, "A @UiEndpoint class cannot have type parameters");
            return;
        }
        if (type.getModifiers().contains(Modifier.PRIVATE)) {
            error(type, "A @UiEndpoint class cannot be private: the generated routes class has to reach it");
            return;
        }
        String base = text(mirror(type, API + "UiEndpoint"), "value");
        String routesPackage = text(mirror(type, API + "UiEndpoint"), "routes").strip();
        if (!routesPackage.isEmpty() && !SourceVersion.isName(routesPackage)) {
            error(type, "'" + routesPackage + "' is not a package name");
            return;
        }
        String stem = text(mirror(type, API + "UiEndpoint"), "name").strip();
        if (!stem.isEmpty() && (!SourceVersion.isIdentifier(stem) || SourceVersion.isKeyword(stem))) {
            error(type, "'" + stem + "' cannot be part of a class name");
            return;
        }
        var routes = new ArrayList<Route>();
        var names = new HashSet<String>();
        var addresses = new HashSet<String>();
        boolean valid = true;
        for (Element member : type.getEnclosedElements()) {
            if (member.getKind() != ElementKind.METHOD) continue;
            var method = (ExecutableElement) member;
            List<String> verbs = VERBS.keySet().stream().filter(verb -> mirror(method, verb) != null).toList();
            if (verbs.isEmpty()) continue;
            if (verbs.size() > 1) {
                error(method, "A method answers one verb; this one carries " + verbs.size());
                valid = false;
                continue;
            }
            Route route = route(method, verbs.get(0), base);
            if (route == null) {
                valid = false;
            } else if (!names.add(method.getSimpleName().toString())) {
                error(method, "Two endpoint methods are named '" + method.getSimpleName()
                        + "'; each needs its own name, because the route constant and the trigger method are named after it");
                valid = false;
            } else {
                String taken = null;
                for (String path : route.paths()) {
                    if (!addresses.add(route.factory + " " + path) && taken == null) taken = path;
                }
                if (taken != null) {
                    error(method, route.factory.toUpperCase() + " " + taken + " is answered by two methods");
                    valid = false;
                } else {
                    routes.add(route);
                }
            }
        }
        if (valid) write(type, routes, routesPackage, stem);
    }

    private Route route(ExecutableElement method, String verb, String base) {
        AnnotationMirror annotation = mirror(method, verb);
        List<String> paths = texts(annotation, "value").stream().map(value -> join(base, value)).toList();
        if (paths.isEmpty()) {
            error(method, "A route needs a path; @" + verb.substring(API.length()) + "({}) has none");
            return null;
        }
        if (new HashSet<>(paths).size() < paths.size()) {
            error(method, "The paths " + texts(annotation, "value") + " name one address twice: " + paths
                    + ". A path is joined to the class's without a trailing slash, so \"\" and \"/\" are the same");
            return null;
        }
        String path = paths.get(0);
        boolean ok = true;
        if (method.getModifiers().contains(Modifier.PRIVATE) || method.getModifiers().contains(Modifier.STATIC)) {
            error(method, "An endpoint method cannot be private or static");
            ok = false;
        }
        if (!method.getTypeParameters().isEmpty()) {
            error(method, "An endpoint method cannot have type parameters");
            ok = false;
        }
        String wrap = wrap(method.getReturnType());
        if (wrap == null) {
            error(method, "An endpoint method returns UiPage, Optional<UiPage>, UiPatch or UiResponse, not "
                    + method.getReturnType());
            ok = false;
        }

        var placeholders = placeholders(path);
        for (String other : paths.subList(1, paths.size())) {
            if (!new HashSet<>(placeholders(other)).equals(new HashSet<>(placeholders))) {
                error(method, "Every path of a method has the same values: " + path + " has " + placeholders
                        + ", " + other + " has " + placeholders(other));
                ok = false;
            }
        }

        var params = new ArrayList<Param>();
        for (VariableElement variable : method.getParameters()) {
            Param param = param(variable, placeholders, path);
            if (param == null) ok = false;
            else params.add(param);
        }
        // A parameter that could not be placed has been reported; it may be the one a value is waiting for.
        for (String placeholder : ok ? placeholders : List.<String>of()) {
            if (params.stream().noneMatch(p -> p.kind == Kind.PATH && p.key.equals(placeholder))) {
                error(method, "The path " + path + " has a value {" + placeholder
                        + "}, but the method has no parameter named '" + placeholder
                        + "' and none annotated @UiPath(\"" + placeholder + "\")");
                ok = false;
            }
        }
        if (params.stream().filter(p -> p.kind == Kind.BODY || p.kind == Kind.FORM).count() > 1) {
            error(method, "A call has one body, but more than one parameter would be read from it: "
                    + params.stream().filter(p -> p.kind == Kind.BODY || p.kind == Kind.FORM).map(Param::name).toList()
                    + ". Annotate the others with @UiQuery, @UiValue or @UiPath, or name them like a {value} in the path");
            ok = false;
        }
        if (!ok) return null;

        boolean stream = flag(annotation, "stream");
        boolean download = flag(annotation, "download");
        boolean upload = params.stream().anyMatch(p -> p.kind == Kind.UPLOAD || p.kind == Kind.UPLOADS);
        if ((stream ? 1 : 0) + (download ? 1 : 0) + (upload ? 1 : 0) > 1) {
            error(method, "A route is one of: a stream, a download, an upload");
            return null;
        }
        String behavior = stream ? ".streaming()" : download ? ".download()" : upload ? ".upload()" : "";
        return new Route(method, constant(method.getSimpleName().toString()), VERBS.get(verb), path,
                paths.subList(1, paths.size()), placeholders, params, wrap, behavior);
    }

    private static List<String> placeholders(String path) {
        var placeholders = new ArrayList<String>();
        for (String segment : path.split("/")) {
            if (segment.length() > 2 && segment.startsWith("{") && segment.endsWith("}")) {
                placeholders.add(segment.substring(1, segment.length() - 1));
            }
        }
        return placeholders;
    }

    private Param param(VariableElement variable, List<String> placeholders, String path) {
        String name = variable.getSimpleName().toString();
        TypeMirror type = variable.asType();
        String typeName = type.toString();

        AnnotationMirror query = mirror(variable, API + "UiQuery");
        if (query != null) {
            if (!scalar(type)) {
                error(variable, "A @UiQuery parameter is a String, int, long, boolean, UUID or enum, not " + typeName);
                return null;
            }
            String key = text(query, "value");
            boolean required = flag(query, "required");
            List<String> fallbacks = texts(query, "fallback");
            if (fallbacks.size() > 1 || required && !fallbacks.isEmpty()) {
                error(variable, fallbacks.size() > 1 ? "A @UiQuery parameter has one fallback, not " + fallbacks.size()
                        : "A @UiQuery parameter is required or has a fallback, not both");
                return null;
            }
            String fallback = fallbacks.isEmpty() ? null : fallbacks.get(0);
            if (fallback != null && !fallback.isBlank() && !reads(fallback.strip(), type)) {
                error(variable, "The fallback \"" + fallback + "\" is not a " + typeName);
                return null;
            }
            return new Param(Kind.QUERY, name, key.isEmpty() ? name : key, type, required, fallback);
        }
        AnnotationMirror header = mirror(variable, API + "UiRequestHeader");
        if (header != null) {
            if (!typeName.equals("java.lang.String") && !typeName.equals("java.util.Optional<java.lang.String>")) {
                error(variable, "A @UiRequestHeader parameter is a String or an Optional<String>, not " + typeName);
                return null;
            }
            return new Param(Kind.HEADER, name, text(header, "value"), type);
        }
        AnnotationMirror pathValue = mirror(variable, API + "UiPath");
        if (pathValue != null) {
            String key = text(pathValue, "value");
            if (!placeholders.contains(key)) {
                error(variable, "The path " + path + " has no {" + key + "}");
                return null;
            }
            if (!scalar(type)) {
                error(variable, "A path value is a String, int, long, UUID or enum, not " + typeName);
                return null;
            }
            return new Param(Kind.PATH, name, key, type);
        }
        AnnotationMirror upload = mirror(variable, API + "UiUploaded");
        if (upload != null) {
            boolean one = typeName.equals(API + "UiUploadedFile");
            if (!one && !typeName.equals("java.util.List<" + API + "UiUploadedFile>")) {
                error(variable, "A @UiUploaded parameter is a UiUploadedFile or a List<UiUploadedFile>, not " + typeName);
                return null;
            }
            return new Param(one ? Kind.UPLOAD : Kind.UPLOADS, name, text(upload, "value"), type,
                    flag(upload, "required"), null);
        }
        AnnotationMirror body = mirror(variable, API + "UiBody");
        if (body != null && !typeName.equals(STRING_MAP)) {
            if (!typeName.equals(OBJECT_MAP) && (scalar(type) || !(type instanceof DeclaredType declared)
                    || !declared.getTypeArguments().isEmpty())) {
                error(variable, "A @UiBody parameter is a class or record without type parameters or a"
                        + " Map<String, Object>, not " + typeName);
                return null;
            }
            return new Param(Kind.BODY, name, null, type, flag(body, "required"), null);
        }
        AnnotationMirror value = mirror(variable, API + "UiValue");
        if (value != null) {
            if (type.getKind().isPrimitive()) {
                error(variable, "A @UiValue parameter is an object, not " + typeName + ": the host may not have put one in");
                return null;
            }
            return new Param(Kind.VALUE, name, text(value, "value"), type);
        }

        switch (typeName) {
            case API + "UiRequest":
                return new Param(Kind.REQUEST, name, null, type);
            case API + "UiSession":
                return new Param(Kind.SESSION, name, null, type);
            case "java.security.Principal":
                return new Param(Kind.USER, name, null, type);
            case "java.util.Locale":
                return new Param(Kind.LOCALE, name, null, type);
            case API + "UiUploadedFile":
                return new Param(Kind.UPLOAD, name, null, type);
            case "java.util.List<" + API + "UiUploadedFile>":
                return new Param(Kind.UPLOADS, name, null, type);
            case STRING_MAP:
                return new Param(Kind.FORM, name, null, type);
            default:
        }
        if (placeholders.contains(name)) {
            if (!scalar(type)) {
                error(variable, "A path value is a String, int, long, UUID or enum, not " + typeName);
                return null;
            }
            return new Param(Kind.PATH, name, name, type);
        }
        if (scalar(type)) {
            error(variable, "Where does '" + name + "' come from? The path " + path + " has no {" + name
                    + "}. Annotate it with @UiQuery, @UiValue or @UiPath");
            return null;
        }
        if (typeName.equals(OBJECT_MAP)) return new Param(Kind.BODY, name, null, type, true, null);
        if (!(type instanceof DeclaredType declared) || !declared.getTypeArguments().isEmpty()) {
            error(variable, "'" + name + "' would be read from the body, which is a class or record without type"
                    + " parameters or a Map<String, Object>, not " + typeName);
            return null;
        }
        return new Param(Kind.BODY, name, null, type, true, null);
    }

    /** Whether a fallback can be read as the parameter's type; only numbers are checked here. */
    private static boolean reads(String fallback, TypeMirror type) {
        try {
            switch (type.toString()) {
                case "int", "java.lang.Integer" -> Integer.parseInt(fallback);
                case "long", "java.lang.Long" -> Long.parseLong(fallback);
                case "java.util.UUID" -> java.util.UUID.fromString(fallback);
                default -> {
                }
            }
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private boolean scalar(TypeMirror type) {
        if (type.getKind() == TypeKind.INT || type.getKind() == TypeKind.LONG || type.getKind() == TypeKind.BOOLEAN) {
            return true;
        }
        if (type.getKind() != TypeKind.DECLARED) return false;
        Element element = processingEnv.getTypeUtils().asElement(type);
        return SCALARS.contains(type.toString()) || element.getKind() == ElementKind.ENUM;
    }

    /** How the method's result becomes a {@code UiResponse}; null when it cannot. */
    private String wrap(TypeMirror returned) {
        String name = returned.toString();
        if (name.equals(MODEL + "UiPage") || name.equals("java.util.Optional<" + MODEL + "UiPage>")) {
            return "UiResponse.page(%s)";
        }
        if (name.equals(MODEL + "UiPatch")) return "UiResponse.patch(%s)";
        TypeElement response = processingEnv.getElementUtils().getTypeElement(API + "UiResponse");
        if (response != null && returned.getKind() == TypeKind.DECLARED
                && processingEnv.getTypeUtils().isAssignable(returned, response.asType())) {
            return "%s";
        }
        return null;
    }

    // ---- writing the companion ----

    private void write(TypeElement type, List<Route> routes, String routesPackage, String stem) {
        String pkg = processingEnv.getElementUtils().getPackageOf(type).getQualifiedName().toString();
        if (routesPackage.isEmpty()) routesPackage = pkg;
        String target = type.getQualifiedName().toString();
        String simple = type.getSimpleName().toString();
        if (stem.isEmpty()) {
            stem = simple.endsWith("Endpoints") ? simple.substring(0, simple.length() - 9)
                    : simple.endsWith("Endpoint") ? simple.substring(0, simple.length() - 8) : simple;
        }
        String routesName = stem + "Routes";
        String bindingName = stem + "Binding";
        String generated = "@javax.annotation.processing.Generated(\"" + getClass().getName() + "\")\n";

        // The routes: addresses and triggers, and nothing that refers to the annotated class.
        var head = new StringBuilder();
        if (!routesPackage.isEmpty()) head.append("package ").append(routesPackage).append(";\n\n");
        head.append("import ").append(API).append("UiRoute;\n");
        head.append("import ").append(MODEL).append("UiNode;\n");
        head.append("import ").append(MODEL).append("UiTrigger;\n\n");
        var out = new StringBuilder();
        out.append("/**\n * The routes of {@code ").append(simple).append("}: each as a constant and as a method that builds the\n")
                .append(" * trigger of a button that calls it. Written by the annotation processor; change the\n")
                .append(" * annotated class, not this one.\n */\n").append(generated);
        out.append("public final class ").append(routesName).append(" {\n\n");
        for (Route route : routes) {
            out.append("    public static final UiRoute ").append(route.constant).append(" = UiRoute.")
                    .append(route.factory).append("(\"").append(escape(route.path)).append("\")")
                    .append(route.behavior).append(";\n");
        }
        out.append("\n    private ").append(routesName).append("() {\n    }\n");
        for (Route route : routes) {
            triggers(out, simple, route, false);
            if (!route.placeholders.isEmpty()) triggers(out, simple, route, true);
        }
        out.append("}\n");
        String routesClass = qualified(routesPackage, routesName);
        if (!emit(type, routesClass, head + shorten(out.toString(), routesPackage))) return;

        // The binding: the handle(...) calls, next to the annotated class.
        head = new StringBuilder();
        if (!pkg.isEmpty()) head.append("package ").append(pkg).append(";\n\n");
        head.append("import ").append(API).append("UiEndpointBinding;\n");
        head.append("import ").append(API).append("UiEndpoints;\n");
        head.append("import ").append(API).append("UiResponse;\n");
        if (routes.stream().anyMatch(route -> !route.others.isEmpty())) head.append("import ").append(API).append("UiRoute;\n");
        if (!routesPackage.equals(pkg)) head.append("import ").append(routesClass).append(";\n");
        head.append("\n");
        out = new StringBuilder();
        out.append("/**\n * Binds the routes of {@link ").append(target).append("} to the router: {@link #bind} for an\n")
                .append(" * instance you made yourself; a host that manages objects finds this class by itself.\n")
                .append(" * Written by the annotation processor; change the annotated class, not this one.\n */\n").append(generated);
        out.append("public final class ").append(bindingName).append(" implements UiEndpointBinding<").append(target).append("> {\n");
        out.append("\n    /** The routes of {@code target}; pass the result to {@code UiRouter.add}. */\n");
        boolean unchecked = routes.stream().flatMap(route -> route.params.stream())
                .anyMatch(param -> param.kind == Kind.BODY && param.type.toString().equals(OBJECT_MAP));
        if (unchecked) out.append("    @SuppressWarnings(\"unchecked\")\n");
        out.append("    public static UiEndpoints bind(").append(target).append(" target) {\n");
        out.append("        return router -> {\n");
        for (Route route : routes) {
            var arguments = new ArrayList<String>();
            for (Param param : route.params) arguments.add(read(param));
            String call = "target." + route.method.getSimpleName() + "(" + String.join(", ", arguments) + ")";
            out.append("            router.handle(").append(routesName).append('.').append(route.constant).append(", r -> ")
                    .append(String.format(route.wrap, call)).append(");\n");
            for (String other : route.others) {
                out.append("            router.handle(UiRoute.").append(route.factory).append("(\"").append(escape(other))
                        .append("\")").append(route.behavior).append(", r -> ").append(String.format(route.wrap, call))
                        .append(");\n");
            }
        }
        out.append("        };\n    }\n");
        out.append("\n    @Override\n    public Class<").append(target).append("> type() {\n");
        out.append("        return ").append(target).append(".class;\n    }\n");
        out.append("\n    @Override\n    public UiEndpoints endpoints(").append(target).append(" target) {\n");
        out.append("        return bind(target);\n    }\n}\n");
        String bindingClass = qualified(pkg, bindingName);
        if (emit(type, bindingClass, head + shorten(out.toString(), pkg))) bindings.put(bindingClass, type);
    }

    private static String qualified(String pkg, String name) {
        return pkg.isEmpty() ? name : pkg + "." + name;
    }

    private boolean emit(TypeElement origin, String qualified, String source) {
        try (Writer writer = processingEnv.getFiler().createSourceFile(qualified, origin).openWriter()) {
            writer.write(source);
            return true;
        } catch (IOException e) {
            error(origin, "Could not write " + qualified + ": " + e.getMessage());
            return false;
        }
    }

    /**
     * Drops the package from the names of types that need none where the
     * class is written — its own package's and {@code java.lang}'s — so that
     * what was generated reads like what one would have typed.
     */
    static String shorten(String body, String pkg) {
        String shortened = body.replaceAll("\\bjava\\.lang\\.(?=[A-Z])", "");
        return pkg.isEmpty() ? shortened
                : shortened.replaceAll("(?<![\\w.])" + java.util.regex.Pattern.quote(pkg) + "\\.(?=[A-Z])", "");
    }

    /** The expression that reads one parameter from the request {@code r}. */
    private String read(Param param) {
        String type = param.type.getKind().isPrimitive() ? param.type.toString()
                : processingEnv.getTypeUtils().erasure(param.type).toString();
        boolean text = type.equals("java.lang.String");
        return switch (param.kind) {
            case PATH -> text ? "r.path(\"" + param.key + "\")" : "r.path(\"" + param.key + "\", " + type + ".class)";
            case QUERY -> param.required ? "r.requireQuery(\"" + escape(param.key) + "\", " + type + ".class)"
                    : param.fallback != null ? "r.query(\"" + escape(param.key) + "\", " + type + ".class, \""
                    + escape(param.fallback) + "\")"
                    : text ? "r.query(\"" + escape(param.key) + "\")"
                    : "r.query(\"" + escape(param.key) + "\", " + type + ".class)";
            case HEADER -> text ? "r.header(\"" + escape(param.key) + "\")"
                    : "java.util.Optional.ofNullable(r.header(\"" + escape(param.key) + "\"))";
            case VALUE -> param.key.isEmpty() ? "r.value(" + type + ".class)"
                    : "r.value(\"" + escape(param.key) + "\", " + type + ".class)";
            case REQUEST -> "r";
            case SESSION -> "r.session()";
            case USER -> "r.user()";
            case LOCALE -> "r.locale()";
            case UPLOAD -> param.key == null ? "r.uploads().isEmpty() ? null : r.uploads().get(0)"
                    : param.required ? "r.requireUploads(\"" + escape(param.key) + "\").get(0)"
                    : "r.uploads(\"" + escape(param.key) + "\").stream().findFirst().orElse(null)";
            case UPLOADS -> param.key == null ? "r.uploads()"
                    : (param.required ? "r.requireUploads" : "r.uploads") + "(\"" + escape(param.key) + "\")";
            case FORM -> "r.form()";
            case BODY -> (param.required ? "r.requireBody(" : "r.body(") + type + ".class)";
        };
    }

    /**
     * The trigger method of a route — or, with {@code row}, the one for a
     * table's row action, where the row fills in the last path value. A route
     * that reads a body gets the method twice: taking the id of the node whose
     * values are sent, and taking that node.
     */
    private void triggers(StringBuilder out, String target, Route route, boolean row) {
        String method = route.method.getSimpleName() + (row ? "Row" : "");
        int given = route.placeholders.size() - (row ? 1 : 0);
        var declared = new ArrayList<String>();
        var passed = new ArrayList<String>();
        var pathValues = new ArrayList<String>();
        for (int i = 0; i < given; i++) {
            Param param = route.path(route.placeholders.get(i));
            declared.add(param.type + " " + param.name);
            passed.add(param.name);
            pathValues.add(param.name);
        }
        if (row) pathValues.add("UiRoute.ROW_ID");
        var chain = new StringBuilder(route.constant + ".to(" + String.join(", ", pathValues) + ")");
        for (Param param : route.params) {
            if (param.kind != Kind.QUERY) continue;
            String type = param.type instanceof PrimitiveType primitive
                    ? processingEnv.getTypeUtils().boxedClass(primitive).getQualifiedName().toString()
                    : param.type.toString();
            declared.add(type + " " + param.name);
            passed.add(param.name);
            chain.append(".query(\"").append(escape(param.key)).append("\", ").append(param.name).append(")");
        }

        String what = "{@code " + target + "#" + route.method.getSimpleName() + "}";
        if (!route.hasPayload()) {
            out.append("\n    /** Calls ").append(what).append(row ? " for the row of a table: the row's id fills {"
                    + route.placeholders.get(given) + "}" : "").append(". */\n");
            out.append("    public static UiTrigger ").append(method).append("(").append(String.join(", ", declared))
                    .append(") {\n        return ").append(chain).append(".trigger();\n    }\n");
            return;
        }
        String payload = payloadName(route);
        var withId = new ArrayList<>(List.of("String " + payload + "NodeId"));
        withId.addAll(declared);
        out.append("\n    /**\n     * Calls ").append(what).append(row ? " for the row of a table" : "")
                .append(" and sends the values of the node with this id along,\n     * typically a form.\n     */\n");
        out.append("    public static UiTrigger ").append(method).append("(").append(String.join(", ", withId))
                .append(") {\n        return ").append(chain).append(".payload(").append(payload)
                .append("NodeId).trigger();\n    }\n");

        var withNode = new ArrayList<>(List.of("UiNode " + payload));
        withNode.addAll(declared);
        var forwarded = new ArrayList<>(List.of(payload + ".getId()"));
        forwarded.addAll(passed);
        out.append("\n    /** Calls ").append(what).append(row ? " for the row of a table" : "")
                .append(" and sends the values of this node along, typically a form. */\n");
        out.append("    public static UiTrigger ").append(method).append("(").append(String.join(", ", withNode))
                .append(") {\n        return ").append(method).append("(").append(String.join(", ", forwarded))
                .append(");\n    }\n");
    }

    /** A name for the payload parameter that none of the route's own parameters has. */
    private static String payloadName(Route route) {
        String name = "payload";
        while (true) {
            String candidate = name;
            if (route.params.stream().noneMatch(p -> p.name.equals(candidate) || p.name.equals(candidate + "NodeId"))) {
                return name;
            }
            name += "_";
        }
    }

    // ---- the service file ----

    /**
     * Lists every binding under {@code META-INF/services}. An incremental
     * build compiles only some classes, so what an earlier build listed is
     * kept — unless the class it was written for is gone or no longer
     * annotated. A build tool that removes the class of a deleted source
     * does not know about this list; without the check the binding of a
     * deleted class would be looked up at start-up and not found.
     */
    private void writeServices() {
        var all = new TreeMap<String, Element>(bindings);
        var listed = new ArrayList<String>();
        try {
            FileObject existing = processingEnv.getFiler().getResource(StandardLocation.CLASS_OUTPUT, "", SERVICES);
            try (var reader = new BufferedReader(new InputStreamReader(existing.openInputStream(), StandardCharsets.UTF_8))) {
                for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                    if (!line.isBlank()) listed.add(line.strip());
                }
            }
        } catch (IOException | RuntimeException noneYet) {
            // First build: there is no file to keep anything from.
        }
        for (String binding : listed) {
            if (!all.containsKey(binding) && alive(binding)) all.put(binding, null);
        }
        // Nothing was generated and nothing has to go: leave the file, or its absence, alone.
        if (bindings.isEmpty() && all.size() == listed.size()) return;
        try {
            Element[] origins = bindings.values().toArray(Element[]::new);
            FileObject file = processingEnv.getFiler().createResource(StandardLocation.CLASS_OUTPUT, "", SERVICES, origins);
            try (Writer writer = file.openWriter()) {
                for (String binding : all.keySet()) writer.write(binding + "\n");
            }
        } catch (IOException e) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, "Could not write " + SERVICES + ": " + e.getMessage());
        }
    }

    /** Whether a binding an earlier build listed still has its annotated class. */
    private boolean alive(String binding) {
        try {
            TypeElement type = processingEnv.getElementUtils().getTypeElement(binding);
            if (type == null) return false;
            for (TypeMirror implemented : type.getInterfaces()) {
                if (!(implemented instanceof DeclaredType declared) || declared.getTypeArguments().size() != 1
                        || !declared.asElement().toString().equals(API + "UiEndpointBinding")) {
                    continue;
                }
                TypeMirror target = declared.getTypeArguments().get(0);
                if (target.getKind() != TypeKind.DECLARED) return false;
                Element endpoint = processingEnv.getTypeUtils().asElement(target);
                return endpoint != null && mirror(endpoint, API + "UiEndpoint") != null;
            }
            return false;
        } catch (RuntimeException unreadable) {
            // A class file that refers to one that is gone cannot be completed.
            return false;
        }
    }

    // ---- small helpers ----

    private static AnnotationMirror mirror(Element element, String annotation) {
        for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
            if (mirror.getAnnotationType().toString().equals(annotation)) return mirror;
        }
        return null;
    }

    private Object value(AnnotationMirror mirror, String name) {
        for (var entry : processingEnv.getElementUtils().getElementValuesWithDefaults(mirror).entrySet()) {
            if (entry.getKey().getSimpleName().contentEquals(name)) return entry.getValue().getValue();
        }
        return null;
    }

    private String text(AnnotationMirror mirror, String name) {
        Object value = value(mirror, name);
        return value == null ? "" : value.toString();
    }

    /** The texts of an annotation value that is an array. */
    private List<String> texts(AnnotationMirror mirror, String name) {
        var texts = new ArrayList<String>();
        if (value(mirror, name) instanceof List<?> list) {
            for (Object item : list) {
                texts.add(String.valueOf(((javax.lang.model.element.AnnotationValue) item).getValue()));
            }
        }
        return texts;
    }

    private boolean flag(AnnotationMirror mirror, String name) {
        return Boolean.TRUE.equals(value(mirror, name));
    }

    /** The class's path and the method's as one: a single leading slash, none doubled, none trailing. */
    static String join(String base, String path) {
        var joined = new StringBuilder();
        for (String segment : (base + "/" + path).split("/")) {
            if (!segment.isBlank()) joined.append('/').append(segment.strip());
        }
        return joined.isEmpty() ? "/" : joined.toString();
    }

    /** {@code importCsv} → {@code IMPORT_CSV}. */
    static String constant(String method) {
        var constant = new StringBuilder();
        for (int i = 0; i < method.length(); i++) {
            char c = method.charAt(i);
            if (Character.isUpperCase(c) && i > 0 && !Character.isUpperCase(method.charAt(i - 1))) constant.append('_');
            constant.append(Character.toUpperCase(c));
        }
        return constant.toString();
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private void error(Element element, String message) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
    }
}
