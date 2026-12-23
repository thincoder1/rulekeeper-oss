package rulekeeper.sample;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import rulekeeper.scan.CallTracer;
import rulekeeper.scan.MethodFinding;
import rulekeeper.types.TypesFile;

/**
 * The declared types of a {@link TypesFile}, found in the compiled project and judged for safety.
 *
 * <p>A type may be used only if everything RuleKeeper would run to build it and show it is safe: the constructor or
 * factory, {@code show} and {@code amount}, with every project class they reach ({@link CallTracer}). Code with side
 * effects is refused, and nobody can override that. Code that cannot be followed, and start-up code, is refused
 * unless a named person vouched for it in the types file.
 */
public final class ValueTypes {

    /** What became of one declared type. {@code refusal} is null if it can be used. */
    public record Status(TypesFile.ValueType type, String refusal, List<TypesFile.Vouch> vouchedBy) {
    }

    /** The values for a row were refused by the project's own constructor or factory. */
    static final class RefusedValues extends Exception {

        private static final long serialVersionUID = 1L;
        private final String by;

        RefusedValues(String by) {
            this.by = by;
        }

        String by() {
            return by;
        }
    }

    private static final class Resolved {
        private Class<?> type;
        private Executable maker;
        private Method show;
        private Method amount;
        private String refusal;
        private final Set<TypesFile.Vouch> vouches = new LinkedHashSet<>();
    }

    /** Part of the reason given when following stopped at code whose source was not given. */
    public static final String ADD_SOURCE = "add its source folder with --follow-src";

    private final TypesFile file;
    private final CallTracer tracer;
    private final Map<String, Resolved> resolved = new LinkedHashMap<>();

    /** @param file the declared types, or {@link TypesFile#NONE}; methods are followed either way */
    public ValueTypes(TypesFile file, ClassLoader loader, CallTracer tracer) {
        this.file = file;
        this.tracer = tracer;
        for (TypesFile.ValueType t : file.types()) {
            resolved.put(t.simpleName(), find(t, loader));
        }
        for (TypesFile.ValueType t : file.types()) {
            Resolved r = resolved.get(t.simpleName());
            if (r.refusal == null) {
                r.refusal = judge(t, r);
            }
            if (r.refusal == null) {
                r.refusal = unusableValue(t, r); // reads enum constants, which runs the enum, so only after judging
            }
        }
        // a type is only as usable as the types it is built from
        boolean changed = true;
        while (changed) {
            changed = false;
            for (TypesFile.ValueType t : file.types()) {
                Resolved r = resolved.get(t.simpleName());
                for (TypesFile.Part p : t.parts()) {
                    Resolved part = resolved.get(p.simpleType());
                    if (r.refusal == null && part != null && part.refusal != null) {
                        r.refusal = "it is built from " + p.simpleType() + ", which cannot be used";
                        changed = true;
                    }
                }
            }
        }
    }

    public TypesFile file() {
        return file;
    }

    public List<Status> statuses() {
        return file.types().stream().map(t -> {
            Resolved r = resolved.get(t.simpleName());
            return new Status(t, r.refusal, List.copyOf(r.vouches));
        }).toList();
    }

    /** Binary names of the declared classes, as {@link CallTracer} needs them. Classes that do not exist are left out. */
    public static List<String> binaryNames(TypesFile file, ClassLoader loader) {
        return file.types().stream().map(t -> load(t.type(), loader)).filter(c -> c != null).map(Class::getName).toList();
    }

    private static Class<?> load(String dotted, ClassLoader loader) {
        String name = dotted;
        while (true) {
            try {
                return Class.forName(name, false, loader);
            } catch (ClassNotFoundException | LinkageError e) {
                int dot = name.lastIndexOf('.');
                if (dot < 0) {
                    return null;
                }
                name = name.substring(0, dot) + "$" + name.substring(dot + 1);
            }
        }
    }

    private Resolved find(TypesFile.ValueType t, ClassLoader loader) {
        Resolved r = new Resolved();
        r.type = load(t.type(), loader);
        if (r.type == null) {
            r.refusal = "class " + t.type() + " was not found in --classes";
            return r;
        }
        for (Class<?> c = r.type; c != null; c = c.getEnclosingClass()) {
            if (!Modifier.isPublic(c.getModifiers())) {
                r.refusal = c.getSimpleName() + " is not public, so a generated check could not build it";
                return r;
            }
        }
        List<String> wanted = t.parts().stream().map(TypesFile.Part::simpleType).toList();
        Stream<Executable> candidates = t.factory().isEmpty() ? Stream.of(r.type.getDeclaredConstructors())
                : Stream.of(r.type.getDeclaredMethods()).filter(m -> m.getName().equals(t.factory())
                        && Modifier.isStatic(m.getModifiers()) && !m.isSynthetic() && r.type.isAssignableFrom(m.getReturnType()))
                        .map(m -> (Executable) m);
        List<Executable> found = candidates.filter(m -> Modifier.isPublic(m.getModifiers()) && !m.isVarArgs()
                && Stream.of(m.getParameterTypes()).map(Class::getSimpleName).toList().equals(wanted)).toList();
        if (found.size() != 1) {
            r.refusal = (found.isEmpty() ? "no public " : "more than one public ")
                    + (t.factory().isEmpty() ? "constructor" : "static factory") + " matches " + t.signature();
            return r;
        }
        r.maker = found.get(0);
        if (r.type.isInterface() || t.factory().isEmpty() && Modifier.isAbstract(r.type.getModifiers())) {
            r.refusal = "it is abstract, so it cannot be built directly";
            return r;
        }
        for (int i = 0; i < t.parts().size(); i++) {
            TypesFile.Part p = t.parts().get(i);
            Class<?> partType = r.maker.getParameterTypes()[i];
            if (file.bySimpleName(p.simpleType()) != null) {
                Class<?> declared = load(file.bySimpleName(p.simpleType()).type(), loader);
                if (declared != partType) {
                    r.refusal = "its part " + p.name() + " is a " + partType.getName() + ", not the declared " + p.simpleType();
                    return r;
                }
            } else if (!InputGenerator.canParse(partType)) {
                r.refusal = "its part " + p.name() + " is a " + p.simpleType() + ", which is neither a plain value nor a declared type";
                return r;
            }
        }
        try {
            r.show = noArgs(r.type, t.show());
            r.amount = t.amount().isEmpty() ? null : noArgs(r.type, t.amount());
        } catch (NoSuchMethodException e) {
            r.refusal = "it has no public method " + e.getMessage() + "() that returns a value";
            return r;
        }
        if (r.show.getDeclaringClass() == Object.class) {
            r.refusal = "it has no toString() of its own, so results would print as a memory address; name a method in show";
        } else if (r.amount != null && !List.of(java.math.BigDecimal.class, long.class, int.class, Long.class, Integer.class)
                .contains(r.amount.getReturnType())) {
            r.refusal = "amount must name a method that returns BigDecimal, long or int";
        }
        return r;
    }

    private static String unusableValue(TypesFile.ValueType t, Resolved r) {
        for (int i = 0; i < t.parts().size(); i++) {
            String part = t.parts().get(i).name();
            for (String v : t.values().getOrDefault(part, List.of())) {
                try {
                    InputGenerator.parse(v, r.maker.getParameterTypes()[i]);
                } catch (IllegalArgumentException e) {
                    return "a value for " + part + " cannot be used: " + e.getMessage();
                }
            }
        }
        return null;
    }

    private static Method noArgs(Class<?> type, String name) throws NoSuchMethodException {
        try {
            Method m = type.getMethod(name);
            if (!Modifier.isStatic(m.getModifiers()) && m.getReturnType() != void.class) {
                return m;
            }
        } catch (NoSuchMethodException e) {
            // reported below with the name as the user wrote it
        }
        throw new NoSuchMethodException(name);
    }

    private String judge(TypesFile.ValueType t, Resolved r) {
        if (r.type.getName().matches("java\\.(math|time)\\..*")) {
            return null; // the JDK's own number and date types
        }
        List<CallTracer.Problem> problems = new ArrayList<>(trace(r.maker));
        problems.addAll(traceEnums(r.maker));
        problems.addAll(trace(r.show));
        if (r.amount != null) {
            problems.addAll(trace(r.amount));
        }
        return refusal(problems, r.vouches);
    }

    /** Listing an enum's constants runs its start-up code, and recording one runs its toString. */
    private List<CallTracer.Problem> traceEnums(Executable e) {
        List<CallTracer.Problem> problems = new ArrayList<>();
        for (Class<?> type : e.getParameterTypes()) {
            if (type.isEnum() && type.getClassLoader() != null) {
                problems.addAll(tracer.hasSource(type.getName()) ? tracer.trace(type.getName(), "toString", List.of())
                        : noSource(type.getName()));
            }
        }
        return problems;
    }

    private static List<CallTracer.Problem> noSource(String binaryName) {
        String name = binaryName.replace('$', '.');
        return List.of(new CallTracer.Problem(CallTracer.Kind.UNSEEN, name, "the source of " + name + " is not in --src or --follow-src"));
    }

    private List<CallTracer.Problem> trace(Executable e) {
        String owner = e.getDeclaringClass().getName();
        if (owner.equals("java.lang.Enum")) {
            return List.of();
        }
        if (!tracer.hasSource(owner)) {
            return noSource(owner);
        }
        return tracer.trace(owner, e instanceof Constructor ? "<init>" : e.getName(),
                Stream.of(e.getParameterTypes()).map(Class::getSimpleName).map(MethodFinding::simpleTypeName).toList());
    }

    /** The problems nobody vouched for as one sentence, or null if there are none. Adds each vouch relied on. */
    private String refusal(Collection<CallTracer.Problem> problems, Set<TypesFile.Vouch> used) {
        Set<String> open = new LinkedHashSet<>();
        boolean vouchable = true;
        boolean sourceMissing = false;
        for (CallTracer.Problem p : problems) {
            TypesFile.Vouch vouch = p.kind() == CallTracer.Kind.EFFECT ? null : file.vouches().stream()
                    .filter(v -> v.code().equals(p.subject())).findFirst().orElse(null);
            if (vouch != null) {
                used.add(vouch);
            } else {
                open.add(p.text());
                vouchable &= p.kind() != CallTracer.Kind.EFFECT;
                sourceMissing |= tracer.sourceMayBeMissing(p);
            }
        }
        if (open.isEmpty()) {
            return null;
        }
        List<String> first = open.stream().limit(3).toList();
        return String.join("; ", first) + (open.size() > 3 ? "; and " + (open.size() - 3) + " more" : "")
                + (!vouchable ? "" : sourceMissing
                        ? " (if this is your own code, " + ADD_SOURCE + "; otherwise a person can vouch for it in a types file)"
                        : " (a person can vouch for this in a types file)");
    }

    /**
     * Why a method cannot be run, or null if it can: a declared type it needs was refused, or its own code, followed
     * through every project class, is not safe.
     *
     * @param constructor makes the object the method is called on when its class is not declared, or null
     * @param used receives every vouch the answer relies on
     */
    String refusal(MethodFinding finding, Method method, Constructor<?> constructor, Set<TypesFile.Vouch> used) {
        List<TypesFile.Shape> shapes = new ArrayList<>(file.parameters(finding));
        TypesFile.Shape receiver = file.receiver(finding);
        if (receiver != null) {
            shapes.add(receiver);
        }
        for (TypesFile.Shape s : shapes) {
            String why = refusal(s, used);
            if (why != null) {
                return why;
            }
        }
        TypesFile.ValueType declared = file.returned(finding);
        Resolved result = declared == null ? null : resolved.get(declared.simpleName());
        if (result != null && result.refusal != null && (result.type == null || result.type == method.getReturnType())) {
            return "returns a " + declared.simpleName() + ", which cannot be used: " + result.refusal;
        }
        List<CallTracer.Problem> problems = new ArrayList<>(trace(method));
        problems.addAll(traceEnums(method));
        if (constructor != null) {
            problems.addAll(trace(constructor));
        }
        TypesFile.ValueType returned = returned(finding, method);
        if (returned != null) {
            used.addAll(resolved.get(returned.simpleName()).vouches);
        } else if (tracer.hasSource(method.getReturnType().getName())
                && !printsAsAddress(method.getReturnType())) {
            problems.addAll(tracer.trace(method.getReturnType().getName(), "toString", List.of()));
        }
        return refusal(problems, used);
    }

    /** Whether the type has no toString of its own; the sampler then says so instead of recording the result. */
    private static boolean printsAsAddress(Class<?> type) {
        try {
            return type.getMethod("toString").getDeclaringClass() == Object.class;
        } catch (NoSuchMethodException e) {
            return false; // an interface: its classes decide
        }
    }

    private String refusal(TypesFile.Shape shape, Set<TypesFile.Vouch> used) {
        if (!(shape instanceof TypesFile.Built built)) {
            return null;
        }
        Resolved r = resolved.get(built.type().simpleName());
        if (r.refusal != null) {
            return "needs a " + built.type().simpleName() + ", which cannot be used: " + r.refusal;
        }
        used.addAll(r.vouches);
        for (TypesFile.Shape p : built.parts()) {
            refusal(p, used);
        }
        return null;
    }

    /** The class of a declared type, by its simple name. */
    Class<?> classOf(TypesFile.ValueType type) {
        return resolved.get(type.simpleName()).type;
    }

    /** Java types of the plain values an input is made of, in the order of {@link TypesFile.Shape#leaves()}. */
    List<Class<?>> leafTypes(TypesFile.Shape shape, Class<?> declared) {
        if (!(shape instanceof TypesFile.Built built)) {
            return List.of(declared);
        }
        List<Class<?>> types = new ArrayList<>();
        Class<?>[] partTypes = resolved.get(built.type().simpleName()).maker.getParameterTypes();
        for (int i = 0; i < partTypes.length; i++) {
            types.addAll(leafTypes(built.parts().get(i), partTypes[i]));
        }
        return types;
    }

    /** Makes a fresh input from plain values, taking as many from {@code leaves} as it needs. */
    Object build(TypesFile.Shape shape, Iterator<Object> leaves) throws RefusedValues {
        if (!(shape instanceof TypesFile.Built built)) {
            return leaves.next();
        }
        Resolved r = resolved.get(built.type().simpleName());
        List<Object> parts = new ArrayList<>();
        for (TypesFile.Shape p : built.parts()) {
            parts.add(build(p, leaves));
        }
        try {
            Object made = r.maker instanceof Constructor<?> c ? c.newInstance(parts.toArray())
                    : ((Method) r.maker).invoke(null, parts.toArray());
            if (made == null) {
                throw new RefusedValues(built.type().signature());
            }
            return made;
        } catch (InvocationTargetException e) {
            throw new RefusedValues(built.type().signature());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("could not build " + built.type().simpleName() + ": " + e, e);
        }
    }

    /** The declared type a method returns, if it can be used to show results. */
    TypesFile.ValueType returned(MethodFinding finding, Method method) {
        TypesFile.ValueType t = file.returned(finding);
        Resolved r = t == null ? null : resolved.get(t.simpleName());
        return r != null && r.refusal == null && r.type == method.getReturnType() ? t : null;
    }

    /** The text recorded for a result of a declared type. */
    Object show(TypesFile.ValueType type, Object value) throws ReflectiveOperationException {
        return resolved.get(type.simpleName()).show.invoke(value);
    }

    /** The amount of a result of a declared type, or null if the type declares none. */
    Object amount(TypesFile.ValueType type, Object value) throws ReflectiveOperationException {
        Method amount = resolved.get(type.simpleName()).amount;
        return amount == null ? null : amount.invoke(value);
    }
}
