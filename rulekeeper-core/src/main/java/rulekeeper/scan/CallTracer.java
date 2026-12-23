package rulekeeper.scan;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

/**
 * Follows a method through every project class it can reach and reports what makes it unsafe to run.
 *
 * <p>{@link MoneyScanner} judges a method by its own class. That is not enough once RuleKeeper builds a project's own
 * objects, because building one runs the project's constructors and factories. This class reads the source with the
 * JDK's own type checker, looking up other classes in the compiled code, and follows each call into the next class.
 * It never runs the code it reads and writes no files.
 *
 * <p>It errs on the side of refusing: anything it cannot follow is reported as {@link Kind#UNSEEN}, never assumed safe.
 */
public final class CallTracer implements AutoCloseable {

    /** What kind of problem was found, which decides whether a person may vouch for it. */
    public enum Kind {
        /** Changes or reads state, does input/output, or depends on the clock or randomness. Nobody can vouch for it. */
        EFFECT,
        /** Code that could not be followed (a library, or a call that could not be resolved). A person may vouch. */
        UNSEEN,
        /** The class runs code when it is first used that is more than setting constants. A person may vouch. */
        START_UP
    }

    /**
     * One reason a method is not safe to run.
     *
     * @param subject the class the problem is about, as a person names it when vouching (dots for nested classes)
     * @param text    a plain sentence
     */
    public record Problem(Kind kind, String subject, String text) {
    }

    private static final Set<String> COLLECTION_CHANGES = Set.of(
            "put", "putAll", "putIfAbsent", "add", "addAll", "addFirst", "addLast", "remove", "removeIf", "removeAll",
            "removeFirst", "removeLast", "retainAll", "replaceAll", "clear", "set", "offer", "offerFirst", "offerLast",
            "push", "poll", "pollFirst", "pollLast", "pop", "merge", "compute", "computeIfAbsent", "computeIfPresent",
            "replace", "sort", "setValue", "getAndSet", "compareAndSet", "incrementAndGet", "getAndIncrement",
            "addAndGet", "getAndAdd", "decrementAndGet", "getAndDecrement", "updateAndGet", "getAndUpdate",
            "accumulateAndGet", "getAndAccumulate", "lazySet", "increment", "decrement", "accumulate", "setSize",
            "addElement", "drainTo", "setProperty");

    private static final Set<String> TEXT_BUILDER_CHANGES = Set.of(
            "append", "insert", "delete", "deleteCharAt", "replace", "reverse", "setLength", "setCharAt", "appendCodePoint",
            "repeat");

    private static final Set<String> SAFE_LANG = Set.of(
            "String", "CharSequence", "StringBuilder", "StringBuffer", "Integer", "Long", "Short", "Byte", "Double",
            "Float", "Boolean", "Character", "Number", "Math", "StrictMath", "Enum", "Comparable", "Iterable", "Record",
            "Object", "Class", "Throwable", "AutoCloseable", "Runnable");

    private static final Set<String> SAFE_CLASS_CALLS = Set.of(
            "getSimpleName", "getName", "isInstance", "cast", "getEnumConstants", "hashCode", "equals", "toString");

    private static final Set<String> SAFE_UTIL = Set.of(
            "Objects", "Optional", "OptionalInt", "OptionalLong", "OptionalDouble", "Currency", "Locale", "Arrays",
            "Collections", "Collection", "List", "ArrayList", "LinkedList", "Set", "HashSet", "LinkedHashSet", "TreeSet",
            "SortedSet", "NavigableSet", "SequencedCollection", "SequencedMap", "SequencedSet", "Map", "Map$Entry",
            "HashMap", "LinkedHashMap", "TreeMap", "SortedMap", "NavigableMap", "EnumMap", "EnumSet", "Queue", "Deque",
            "ArrayDeque", "PriorityQueue", "Iterator", "ListIterator", "Comparator", "UUID", "StringJoiner", "BitSet",
            "AbstractMap$SimpleEntry", "AbstractMap$SimpleImmutableEntry", "AbstractCollection", "AbstractList",
            "AbstractMap", "AbstractSet", "PrimitiveIterator$OfInt", "HexFormat");

    private static final Set<String> SAFE_CONCURRENT = Set.of(
            "ConcurrentMap", "ConcurrentHashMap", "ConcurrentSkipListMap", "ConcurrentSkipListSet", "ConcurrentNavigableMap",
            "CopyOnWriteArrayList", "CopyOnWriteArraySet", "TimeUnit");

    private static final Set<String> OBJECT_CALLS = Set.of("toString", "equals", "hashCode", "compareTo");

    private static final Set<String> CLOCK_OR_RANDOM = Set.of(
            "now", "systemDefault", "systemUTC", "systemDefaultZone", "system", "tick", "tickMinutes", "tickSeconds",
            "tickMillis");

    /** A class as written in the source: just enough to find its code and its subclasses. */
    private static final class ClassInfo {
        private String binaryName;
        private String simpleName;
        private Path file;
        private boolean isRecord;
        private boolean isEnum;
        private boolean isInterface;
        private boolean mutableInstanceFields;
        private final Set<String> supertypes = new LinkedHashSet<>();
        private final Set<String> annotations = new HashSet<>();
        /** Field name to declared type. */
        private final Map<String, String> fields = new LinkedHashMap<>();
        private final Set<String> annotatedFields = new HashSet<>();
        private final List<MethodRef> methods = new ArrayList<>();

        private String displayName() {
            return binaryName.replace('$', '.');
        }

        private boolean lombok(String... names) {
            return Stream.of(names).anyMatch(annotations::contains);
        }
    }

    /** A method by class, name and parameter types (simple names). Constructors are named {@code <init>}. */
    private record MethodRef(String owner, String name, List<String> params, boolean isAbstract) {

        private String key() {
            return owner + "#" + name + "(" + String.join(",", params) + ")";
        }
    }

    /** What one method does itself, before following its calls. */
    private static final class Node {
        private final String label;
        private final Set<Problem> problems = new LinkedHashSet<>();
        private final Set<MethodRef> calls = new LinkedHashSet<>();
        /** Classes this code creates, or whose static members it uses: using them runs their start-up code. */
        private final Set<String> classes = new LinkedHashSet<>();
        /** Static final collections, arrays or mutable objects this code reads: {@code binaryClass#field}. */
        private final Set<String> sharedReads = new LinkedHashSet<>();
        /** Calls toString, equals, hashCode or compareTo on something whose class is not known here. */
        private boolean callsUnknownObject;

        private Node(String label) {
            this.label = label;
        }
    }

    private static final String START_UP = "<clinit>";
    private static final String FIELD_VALUES = "<fields>";

    private final List<Path> sourceRoots;
    private final String classpath;
    private final Map<String, ClassInfo> classes = new LinkedHashMap<>();
    private final Map<String, List<ClassInfo>> bySimpleName = new HashMap<>();
    private final Map<String, List<ClassInfo>> subclasses = new HashMap<>();
    private final Map<String, Node> nodes = new HashMap<>();
    private final Set<Path> read = new HashSet<>();
    /** Static fields whose collection or array the owning class changes somewhere, with the method that does. */
    private final Map<String, String> changedShared = new HashMap<>();
    /** Static final collection, array or object fields that hold a value nobody can change. */
    private final Set<String> fixedShared = new HashSet<>();
    private final Set<String> privateShared = new HashSet<>();
    private final Map<String, Problem> startUp = new HashMap<>();
    private final Map<String, Set<String>> startUpTouches = new HashMap<>();
    private final Set<String> inputClasses = new LinkedHashSet<>();
    /** Shared by all files read, so that the libraries on the class path are opened once. */
    private StandardJavaFileManager libraries;

    /**
     * @param sourceRoots  the project's source folders; a call into a class outside them cannot be followed
     * @param classpath    the project's compiled classes and libraries, separated like a class path
     * @param inputClasses binary names of the project classes inputs are made of; when code calls {@code toString} or
     *                     {@code equals} on an object of unknown class, it is assumed to be one of these
     */
    public CallTracer(List<Path> sourceRoots, String classpath, Collection<String> inputClasses) throws IOException {
        this.sourceRoots = sourceRoots.stream().map(p -> p.toAbsolutePath().normalize()).toList();
        this.classpath = classpath;
        this.inputClasses.addAll(inputClasses);
        index();
    }

    /** Closes the libraries on the class path. */
    @Override
    public void close() throws IOException {
        if (libraries != null) {
            libraries.close();
            libraries = null;
        }
    }

    /** Whether the class's source is in the project. */
    public boolean hasSource(String binaryClass) {
        return classes.containsKey(binaryClass);
    }

    /** Whether the problem is about code outside both the JDK and the source folders given: adding a folder may solve it. */
    public boolean sourceMayBeMissing(Problem p) {
        return p.kind() == Kind.UNSEEN && !isJdk(p.subject())
                && classes.values().stream().noneMatch(c -> c.displayName().equals(p.subject()));
    }

    /**
     * Everything that makes a method unsafe to run and its result unsafe to print, following its calls. Empty means it
     * only calculates.
     *
     * @param params simple names of the parameter types; use the name {@code <init>} for a constructor
     */
    public List<Problem> trace(String binaryClass, String method, List<String> params) {
        MethodRef root = new MethodRef(binaryClass, method, List.copyOf(params), false);
        Set<Problem> found = new LinkedHashSet<>();
        Set<String> touched = new LinkedHashSet<>();
        touched.add(binaryClass);
        follow(List.of(root), found, touched);
        // the result is printed to record it, which may call toString on anything this code made
        Set<String> printed = new HashSet<>();
        List<MethodRef> prints = new ArrayList<>();
        do {
            prints.clear();
            for (String made : List.copyOf(touched)) {
                if (printed.add(made)) {
                    objectCall(made, "toString", prints);
                }
            }
            follow(prints, found, touched);
        } while (!prints.isEmpty());
        Set<String> started = new HashSet<>();
        Deque<String> todo = new ArrayDeque<>(touched);
        while (!todo.isEmpty()) {
            String name = todo.poll();
            if (!started.add(name) || !classes.containsKey(name)) {
                continue;
            }
            for (String parent : classes.get(name).supertypes) {
                bySimpleName.getOrDefault(parent, List.of()).forEach(p -> todo.add(p.binaryName));
            }
            Set<String> more = new LinkedHashSet<>();
            Problem p = startUpProblem(name, more);
            if (p != null) {
                found.add(p);
            }
            todo.addAll(more);
        }
        return List.copyOf(found);
    }

    private Problem startUpProblem(String name, Set<String> touched) {
        if (!startUp.containsKey(name)) {
            Set<Problem> inside = new LinkedHashSet<>();
            Set<String> uses = new LinkedHashSet<>();
            follow(List.of(new MethodRef(name, START_UP, List.of(), false)), inside, uses);
            String display = classes.get(name).displayName();
            startUp.put(name, inside.isEmpty() ? null : new Problem(Kind.START_UP, display, display
                    + " runs code when it is first used: " + inside.stream().limit(3).map(Problem::text).collect(Collectors.joining("; "))
                    + (inside.size() > 3 ? "; and " + (inside.size() - 3) + " more" : "")));
            startUpTouches.put(name, uses);
        }
        touched.addAll(startUpTouches.get(name));
        return startUp.get(name);
    }

    private void follow(List<MethodRef> roots, Set<Problem> found, Set<String> touched) {
        Set<String> seen = new HashSet<>();
        Deque<MethodRef> todo = new ArrayDeque<>(roots);
        while (!todo.isEmpty()) {
            MethodRef ref = todo.poll();
            if (!seen.add(ref.key())) {
                continue;
            }
            for (Node node : bodies(ref, found, todo)) {
                found.addAll(node.problems);
                touched.addAll(node.classes);
                todo.addAll(node.calls);
                for (String field : node.sharedReads) {
                    Problem p = sharedRead(node, field);
                    if (p != null) {
                        found.add(p);
                    }
                }
                if (node.callsUnknownObject) {
                    for (String input : inputClasses) {
                        if (classes.containsKey(input)) {
                            OBJECT_CALLS.forEach(name -> objectCall(input, name, todo));
                        }
                    }
                }
            }
        }
    }

    /** Adds the project's own version of toString, equals, hashCode or compareTo, if the class or a parent has one. */
    private void objectCall(String binaryClass, String name, Collection<MethodRef> into) {
        Deque<String> todo = new ArrayDeque<>(List.of(binaryClass));
        Set<String> seen = new HashSet<>();
        while (!todo.isEmpty()) {
            ClassInfo c = classes.get(todo.poll());
            if (c == null || !seen.add(c.binaryName)) {
                continue;
            }
            List<MethodRef> own = c.methods.stream()
                    .filter(m -> m.name().equals(name) && m.params().size() == (name.equals("equals") || name.equals("compareTo") ? 1 : 0))
                    .toList();
            if (!own.isEmpty()) {
                into.addAll(own);
                continue;
            }
            for (String parent : c.supertypes) {
                bySimpleName.getOrDefault(parent, List.of()).forEach(p -> todo.add(p.binaryName));
            }
        }
    }

    private Problem sharedRead(Node node, String field) {
        if (fixedShared.contains(field)) {
            return null;
        }
        int hash = field.indexOf('#');
        String owner = field.substring(0, hash).replace('$', '.');
        String name = field.substring(hash + 1);
        String changer = changedShared.get(field);
        if (changer == null && privateShared.contains(field)) {
            return null; // nothing outside the class can reach it, and nothing in the class changes it
        }
        return new Problem(Kind.UNSEEN, owner, node.label + " reads the shared object " + simple(owner) + "." + name
                + ", " + (changer == null ? "which other code could change" : "which " + changer + " can change"));
    }

    /** The code a call can reach: the method itself and every version of it in a subclass. */
    private List<Node> bodies(MethodRef ref, Set<Problem> found, Collection<MethodRef> todo) {
        ClassInfo owner = classes.get(ref.owner());
        if (owner == null) {
            return List.of();
        }
        read(owner.file);
        List<Node> result = new ArrayList<>();
        if (ref.name().equals(START_UP) || ref.name().equals(FIELD_VALUES)) {
            Node n = nodes.get(ref.key());
            return n == null ? List.of() : List.of(n);
        }
        List<MethodRef> declared = matching(owner, ref);
        boolean anyBody = false;
        for (MethodRef m : declared) {
            Node n = nodes.get(m.key());
            if (n != null) {
                result.add(n);
                anyBody = true;
            }
        }
        if (declared.isEmpty() && !ref.name().equals("<init>")) {
            Problem p = generated(owner, ref);
            if (p == null) {
                anyBody = true;
            } else if (!inherited(owner, ref, todo)) {
                found.add(p);
                return result;
            } else {
                anyBody = true;
            }
        } else if (declared.isEmpty()) {
            Node plain = nodes.get(ref.key());
            if (plain != null) {
                return List.of(plain); // the constructor the compiler writes when there is none
            }
            if (owner.isRecord || owner.lombok("AllArgsConstructor", "RequiredArgsConstructor", "NoArgsConstructor", "Data", "Value")) {
                for (String parent : owner.supertypes) { // the generated constructor first calls the parent's
                    bySimpleName.getOrDefault(parent, List.of()).stream().filter(p -> !p.isInterface)
                            .forEach(p -> todo.add(new MethodRef(p.binaryName, "<init>", List.of(), false)));
                }
                Node fields = nodes.get(new MethodRef(owner.binaryName, FIELD_VALUES, List.of(), false).key());
                return fields == null ? List.of() : List.of(fields);
            }
            found.add(new Problem(Kind.UNSEEN, owner.displayName(), "a constructor of " + owner.displayName()
                    + " is not in the source"));
            return result;
        }
        if (!ref.name().equals("<init>")) {
            for (ClassInfo sub : allSubclasses(owner)) {
                for (MethodRef m : sub.methods) {
                    if (m.name().equals(ref.name()) && m.params().size() == ref.params().size()) {
                        read(sub.file);
                        Node n = nodes.get(m.key());
                        if (n != null) {
                            result.add(n);
                            anyBody = true;
                        }
                    }
                }
            }
        }
        if (!anyBody) {
            found.add(new Problem(Kind.UNSEEN, owner.displayName(), simple(owner.displayName()) + "." + ref.name()
                    + "() has no code in the source"));
        }
        return result;
    }

    /** Methods of {@code owner} this reference can mean. If the exact parameter types are not found, all with as many. */
    private static List<MethodRef> matching(ClassInfo owner, MethodRef ref) {
        List<MethodRef> sameCount = owner.methods.stream()
                .filter(m -> m.name().equals(ref.name()) && m.params().size() == ref.params().size()).toList();
        List<MethodRef> exact = sameCount.stream().filter(m -> m.params().equals(ref.params())).toList();
        return exact.isEmpty() ? sameCount : exact;
    }

    private boolean inherited(ClassInfo owner, MethodRef ref, Collection<MethodRef> todo) {
        boolean any = false;
        for (String parent : owner.supertypes) {
            for (ClassInfo p : bySimpleName.getOrDefault(parent, List.of())) {
                if (!matching(p, ref).isEmpty() || inherited(p, ref, todo)) {
                    todo.add(new MethodRef(p.binaryName, ref.name(), ref.params(), false));
                    any = true;
                }
            }
        }
        return any;
    }

    /**
     * Judges a method that is called but not written in the class: one the compiler writes (records, enums) or Lombok
     * writes from an annotation. Returns null if it only reads the object, otherwise the problem.
     */
    private Problem generated(ClassInfo owner, MethodRef ref) {
        String where = simple(owner.displayName()) + "." + ref.name() + "()";
        String name = ref.name();
        if (owner.isRecord && ref.params().isEmpty() && owner.fields.containsKey(name)) {
            return null;
        }
        if (owner.isEnum && (name.equals("values") || name.equals("valueOf") || name.equals("toString"))) {
            return null;
        }
        if (ref.params().isEmpty() && getterField(owner, name) != null) {
            return null;
        }
        if (ref.params().size() == 1 && name.matches("set[A-Z].*") && owner.fields.containsKey(decapitalize(name.substring(3)))) {
            return new Problem(Kind.EFFECT, owner.displayName(), where + " changes the object");
        }
        boolean writesObjectCalls = owner.isRecord || owner.lombok("Data", "Value")
                || name.equals("toString") && owner.lombok("ToString")
                || (name.equals("equals") || name.equals("hashCode")) && owner.lombok("EqualsAndHashCode");
        if (OBJECT_CALLS.contains(name) && writesObjectCalls) {
            boolean ownTypes = owner.fields.values().stream().anyMatch(t -> bySimpleName.containsKey(MethodFinding.simpleTypeName(t)));
            if (!ownTypes) {
                return null;
            }
        }
        return new Problem(Kind.UNSEEN, owner.displayName(), where + " is not in the source (it may be generated)");
    }

    private static String getterField(ClassInfo owner, String name) {
        String field = name.matches("get[A-Z].*") ? decapitalize(name.substring(3))
                : name.matches("is[A-Z].*") ? decapitalize(name.substring(2)) : null;
        if (field == null) {
            return null;
        }
        String found = owner.fields.containsKey(field) ? field : owner.fields.containsKey(name) ? name : null;
        boolean lombok = owner.lombok("Getter", "Data", "Value") || found != null && owner.annotatedFields.contains(found);
        return lombok ? found : null;
    }

    private static String decapitalize(String s) {
        return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    private Set<ClassInfo> allSubclasses(ClassInfo owner) {
        Set<ClassInfo> all = new LinkedHashSet<>();
        Deque<ClassInfo> todo = new ArrayDeque<>(List.of(owner));
        while (!todo.isEmpty()) {
            for (ClassInfo sub : subclasses.getOrDefault(todo.poll().simpleName, List.of())) {
                if (sub != owner && all.add(sub)) {
                    todo.add(sub);
                }
            }
        }
        return all;
    }

    private static String simple(String displayName) {
        return displayName.substring(displayName.lastIndexOf('.') + 1);
    }

    // ---------------------------------------------------------------- reading the source

    private void index() throws IOException {
        List<Path> files = new ArrayList<>();
        for (Path root : sourceRoots) {
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(p -> p.toString().endsWith(".java") && !p.endsWith("module-info.java")).sorted().forEach(files::add);
            }
        }
        if (files.isEmpty()) {
            return;
        }
        JavaCompiler compiler = compiler();
        try (StandardJavaFileManager fm = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            JavacTask task = (JavacTask) compiler.getTask(null, fm, d -> { }, List.of("-proc:none"), null,
                    fm.getJavaFileObjectsFromPaths(files));
            for (CompilationUnitTree unit : task.parse()) {
                String pkg = unit.getPackageName() == null ? "" : unit.getPackageName() + ".";
                Path file = Path.of(unit.getSourceFile().toUri());
                for (Tree type : unit.getTypeDecls()) {
                    if (type instanceof ClassTree c) {
                        index(c, pkg + c.getSimpleName(), file);
                    }
                }
            }
        }
        for (ClassInfo c : classes.values()) {
            bySimpleName.computeIfAbsent(c.simpleName, k -> new ArrayList<>()).add(c);
            c.supertypes.forEach(s -> subclasses.computeIfAbsent(s, k -> new ArrayList<>()).add(c));
        }
    }

    private void index(ClassTree tree, String binaryName, Path file) {
        ClassInfo c = new ClassInfo();
        c.binaryName = binaryName;
        c.simpleName = tree.getSimpleName().toString();
        c.file = file;
        c.isRecord = tree.getKind() == Tree.Kind.RECORD;
        c.isEnum = tree.getKind() == Tree.Kind.ENUM;
        if (tree.getExtendsClause() != null) {
            c.supertypes.add(MethodFinding.simpleTypeName(tree.getExtendsClause().toString()));
        }
        tree.getImplementsClause().forEach(t -> c.supertypes.add(MethodFinding.simpleTypeName(t.toString())));
        tree.getModifiers().getAnnotations().forEach(a -> c.annotations.add(MethodFinding.simpleTypeName(a.getAnnotationType().toString())));
        c.isInterface = tree.getKind() == Tree.Kind.INTERFACE;
        for (Tree member : tree.getMembers()) {
            if (member instanceof ClassTree nested) {
                index(nested, binaryName + "$" + nested.getSimpleName(), file);
            } else if (member instanceof VariableTree f) {
                String name = f.getName().toString();
                c.fields.put(name, String.valueOf(f.getType()));
                if (f.getModifiers().getAnnotations().stream().anyMatch(a -> a.getAnnotationType().toString().endsWith("Getter"))) {
                    c.annotatedFields.add(name);
                }
                Set<Modifier> flags = f.getModifiers().getFlags();
                if (!flags.contains(Modifier.STATIC) && !flags.contains(Modifier.FINAL) && !c.isRecord && !c.isEnum && !c.isInterface) {
                    c.mutableInstanceFields = true;
                }
            } else if (member instanceof MethodTree m) {
                c.methods.add(new MethodRef(binaryName, m.getName().toString(), paramTypes(m), m.getBody() == null));
            }
        }
        classes.put(binaryName, c);
    }

    private static List<String> paramTypes(MethodTree m) {
        return m.getParameters().stream().map(p -> MethodFinding.simpleTypeName(String.valueOf(p.getType()))).toList();
    }

    private static JavaCompiler compiler() {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("A JDK is required to read sources (a JRE has no Java parser).");
        }
        return compiler;
    }

    /**
     * Type-checks one source file on its own and records what each of its methods does. Other classes come from the
     * compiled code, so methods an annotation processor wrote (Lombok) are visible to the files that call them.
     */
    private void read(Path file) {
        if (!read.add(file)) {
            return;
        }
        JavaCompiler compiler = compiler();
        try {
            if (libraries == null) {
                libraries = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8);
            }
            JavacTask task = (JavacTask) compiler.getTask(null, libraries, d -> { },
                    List.of("-proc:none", "-implicit:none", "-classpath", classpath, "-sourcepath", "", "-XDshould-stop.ifError=FLOW"),
                    null, libraries.getJavaFileObjectsFromPaths(List.of(file)));
            List<CompilationUnitTree> units = new ArrayList<>();
            task.parse().forEach(units::add);
            task.analyze();
            for (CompilationUnitTree unit : units) {
                String pkg = unit.getPackageName() == null ? "" : unit.getPackageName() + ".";
                for (Tree type : unit.getTypeDecls()) {
                    if (type instanceof ClassTree c) {
                        readClass(task, unit, new TreePath(new TreePath(unit), c), c, pkg + c.getSimpleName());
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            for (ClassInfo c : classes.values()) {
                if (c.file.equals(file)) {
                    Node broken = new Node(c.simpleName);
                    broken.problems.add(new Problem(Kind.UNSEEN, c.displayName(), c.displayName() + " could not be read (" + e + ")"));
                    c.methods.forEach(m -> nodes.putIfAbsent(m.key(), broken));
                    nodes.putIfAbsent(new MethodRef(c.binaryName, START_UP, List.of(), false).key(), broken);
                }
            }
        }
    }

    private void readClass(JavacTask task, CompilationUnitTree unit, TreePath path, ClassTree tree, String binaryName) {
        ClassInfo info = classes.get(binaryName);
        String simple = tree.getSimpleName().toString();
        Node startUpNode = new Node(simple + " start-up code");
        Node fieldNode = new Node(simple + " field values");
        nodes.put(new MethodRef(binaryName, START_UP, List.of(), false).key(), startUpNode);
        nodes.put(new MethodRef(binaryName, FIELD_VALUES, List.of(), false).key(), fieldNode);
        for (Tree member : tree.getMembers()) {
            TreePath memberPath = new TreePath(path, member);
            if (member instanceof ClassTree nested) {
                readClass(task, unit, memberPath, nested, binaryName + "$" + nested.getSimpleName());
            } else if (member instanceof VariableTree field) {
                boolean isStatic = field.getModifiers().getFlags().contains(Modifier.STATIC)
                        || tree.getKind() == Tree.Kind.INTERFACE;
                Body body = new Body(task, info, isStatic ? startUpNode : fieldNode, isStatic, !isStatic);
                if (field.getInitializer() != null) {
                    body.scan(new TreePath(memberPath, field.getInitializer()), null);
                }
                if (isStatic) {
                    describeShared(body, info, field, field.getInitializer());
                }
            } else if (member instanceof BlockTree block) {
                new Body(task, info, block.isStatic() ? startUpNode : fieldNode, block.isStatic(), !block.isStatic())
                        .scan(memberPath, null);
            } else if (member instanceof MethodTree method) {
                boolean constructor = method.getName().contentEquals("<init>");
                String label = constructor ? "new " + simple + "()" : simple + "." + method.getName() + "()";
                MethodRef ref = new MethodRef(binaryName, method.getName().toString(), paramTypes(method), false);
                if (method.getModifiers().getFlags().contains(Modifier.NATIVE)) {
                    Node n = new Node(label);
                    n.problems.add(new Problem(Kind.UNSEEN, info.displayName(), label + " is native code"));
                    nodes.put(ref.key(), n);
                } else if (method.getBody() != null) {
                    Node n = new Node(label);
                    if (constructor) {
                        n.calls.add(new MethodRef(binaryName, FIELD_VALUES, List.of(), false));
                    }
                    new Body(task, info, n, false, constructor).scan(new TreePath(memberPath, method.getBody()), null);
                    nodes.put(ref.key(), n);
                }
            }
        }
    }

    /** Remembers whether a static final field holds something that cannot change once set. */
    private void describeShared(Body body, ClassInfo info, VariableTree field, ExpressionTree initializer) {
        String key = info.binaryName + "#" + field.getName();
        if (field.getModifiers().getFlags().contains(Modifier.PRIVATE)) {
            privateShared.add(key);
        }
        if (initializer instanceof MethodInvocationTree call) {
            String select = call.getMethodSelect().toString();
            if (select.matches("(java\\.util\\.)?(List|Set|Map)\\.(of|copyOf|ofEntries)")
                    || select.matches("(java\\.util\\.)?Collections\\.(unmodifiable|empty|singleton).*")) {
                fixedShared.add(key);
            }
        }
    }

    /** Walks one method body with full type information. */
    private final class Body extends TreePathScanner<Void, Void> {

        private final Trees trees;
        private final javax.lang.model.util.Elements elements;
        private final javax.lang.model.util.Types types;
        private final ClassInfo current;
        private final Node node;
        private final boolean startUpCode;
        private final boolean makingObject;
        /** Local variables that hold a collection, array or text builder this code made itself. */
        private final Set<Element> own = new HashSet<>();

        private Body(JavacTask task, ClassInfo current, Node node, boolean startUpCode, boolean makingObject) {
            this.trees = Trees.instance(task);
            this.elements = task.getElements();
            this.types = task.getTypes();
            this.current = current;
            this.node = node;
            this.startUpCode = startUpCode;
            this.makingObject = makingObject;
        }

        private void effect(String what) {
            node.problems.add(new Problem(Kind.EFFECT, current.displayName(), node.label + " " + what));
        }

        private void unseen(String subject, String what) {
            node.problems.add(new Problem(Kind.UNSEEN, subject.replace('$', '.'), node.label + " " + what));
        }

        // Only the tree itself decides the answer to these two questions, not where it sits.
        private Element element(Tree tree) {
            Element e = trees.getElement(new TreePath(getCurrentPath(), tree));
            return e == null || e.asType().getKind() == TypeKind.ERROR ? null : e;
        }

        private TypeMirror type(Tree tree) {
            TypeMirror t = trees.getTypeMirror(new TreePath(getCurrentPath(), tree));
            return t == null || t.getKind() == TypeKind.ERROR ? null : t;
        }

        private String binaryName(TypeElement t) {
            return elements.getBinaryName(t).toString();
        }

        private String ownerOf(Element member) {
            Element e = member.getEnclosingElement();
            while (e != null && !(e instanceof TypeElement)) {
                e = e.getEnclosingElement();
            }
            return e == null ? "" : binaryName((TypeElement) e);
        }

        // ---- variables and fields

        @Override
        public Void visitVariable(VariableTree tree, Void unused) {
            Element e = trees.getElement(getCurrentPath());
            if (e != null && tree.getInitializer() != null && isFresh(tree.getInitializer())) {
                own.add(e);
            }
            return super.visitVariable(tree, unused);
        }

        /** Whether the expression makes a new object rather than handing over an existing one. */
        private boolean isFresh(ExpressionTree tree) {
            ExpressionTree e = strip(tree);
            if (e instanceof NewArrayTree) {
                return true;
            }
            if (e instanceof NewClassTree) {
                return true;
            }
            return e instanceof MethodInvocationTree call && call.getMethodSelect().toString()
                    .matches("(java\\.util\\.)?Arrays\\.(copyOf|copyOfRange)|.*\\.clone|.*\\.toCharArray|.*\\.toArray|.*\\.split");
        }

        private boolean isOwn(ExpressionTree tree) {
            ExpressionTree e = strip(tree);
            if (isFresh(e)) {
                return true;
            }
            if (e instanceof IdentifierTree || e instanceof MemberSelectTree) {
                Element x = element(e);
                if (x != null && own.contains(x)) {
                    return true;
                }
                return x != null && x.getKind() == ElementKind.FIELD && ownField(e, x);
            }
            // text builders return themselves: new StringBuilder().append(a).append(b)
            if (e instanceof MethodInvocationTree call && call.getMethodSelect() instanceof MemberSelectTree select) {
                TypeMirror t = type(e);
                if (t != null && t.toString().matches("java\\.lang\\.String(Builder|Buffer)")) {
                    return isOwn(select.getExpression());
                }
            }
            return false;
        }

        private static ExpressionTree strip(ExpressionTree tree) {
            ExpressionTree e = tree;
            while (true) {
                if (e instanceof ParenthesizedTree p) {
                    e = p.getExpression();
                } else if (e instanceof TypeCastTree c) {
                    e = c.getExpression();
                } else {
                    return e;
                }
            }
        }

        /** A field of the object being made, or a static field of the class being started. */
        private boolean ownField(ExpressionTree e, Element field) {
            boolean unqualified = e instanceof IdentifierTree
                    || e instanceof MemberSelectTree s && s.getExpression().toString().equals("this");
            boolean isStatic = field.getModifiers().contains(Modifier.STATIC);
            if (isStatic) {
                return startUpCode && ownerOf(field).equals(current.binaryName);
            }
            return makingObject && unqualified;
        }

        private void write(ExpressionTree target) {
            ExpressionTree e = strip(target);
            if (e instanceof ArrayAccessTree access) {
                if (!isOwn(access.getExpression())) {
                    Element x = element(strip(access.getExpression()));
                    markChanged(x);
                    effect("changes an array it did not make (" + access.getExpression() + ")");
                }
                return;
            }
            Element x = element(e);
            if (x == null) {
                unseen(current.displayName(), "sets " + e + ", which could not be resolved");
            } else if (x.getKind() == ElementKind.FIELD && !ownField(e, x)) {
                effect(x.getModifiers().contains(Modifier.STATIC)
                        ? "changes the shared field " + simple(ownerOf(x).replace('$', '.')) + "." + x.getSimpleName()
                        : "changes the field '" + x.getSimpleName() + "' of an object");
            }
        }

        private void markChanged(Element field) {
            if (field != null && field.getKind() == ElementKind.FIELD && field.getModifiers().contains(Modifier.STATIC)) {
                changedShared.putIfAbsent(ownerOf(field) + "#" + field.getSimpleName(), node.label);
            }
        }

        @Override
        public Void visitAssignment(AssignmentTree tree, Void unused) {
            write(tree.getVariable());
            Element target = element(strip(tree.getVariable()));
            if (target != null && !isFresh(tree.getExpression())) {
                own.remove(target);
            }
            if (!(strip(tree.getVariable()) instanceof IdentifierTree)) {
                ExpressionTree v = strip(tree.getVariable());
                if (v instanceof MemberSelectTree s) {
                    scan(s.getExpression(), unused);
                } else {
                    scan(v, unused);
                }
            }
            return scan(tree.getExpression(), unused);
        }

        @Override
        public Void visitCompoundAssignment(CompoundAssignmentTree tree, Void unused) {
            write(tree.getVariable());
            TypeMirror t = type(tree.getVariable());
            if (t != null && t.toString().equals("java.lang.String")) {
                usesObject(type(tree.getExpression()), Set.of("toString"));
            }
            return super.visitCompoundAssignment(tree, unused);
        }

        @Override
        public Void visitUnary(UnaryTree tree, Void unused) {
            switch (tree.getKind()) {
                case POSTFIX_INCREMENT, PREFIX_INCREMENT, POSTFIX_DECREMENT, PREFIX_DECREMENT -> write(tree.getExpression());
                default -> {
                }
            }
            return super.visitUnary(tree, unused);
        }

        @Override
        public Void visitIdentifier(IdentifierTree tree, Void unused) {
            readField(trees.getElement(getCurrentPath()));
            return super.visitIdentifier(tree, unused);
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree tree, Void unused) {
            readField(trees.getElement(getCurrentPath()));
            return super.visitMemberSelect(tree, unused);
        }

        private void readField(Element e) {
            if (e == null || e.getKind() == ElementKind.ENUM_CONSTANT && !classes.containsKey(ownerOf(e))) {
                return;
            }
            if (e.getKind() == ElementKind.ENUM_CONSTANT) {
                node.classes.add(ownerOf(e));
                calledFromOutside((TypeElement) e.getEnclosingElement());
                return;
            }
            if (e.getKind() != ElementKind.FIELD || !e.getModifiers().contains(Modifier.STATIC) || !(e instanceof VariableElement v)
                    || e.getSimpleName().contentEquals("class")) {
                return;
            }
            if (v.getConstantValue() != null) {
                return; // the compiler copies constants into the caller
            }
            String owner = ownerOf(e);
            if (!classes.containsKey(owner)) {
                if (!isJdk(owner)) {
                    unseen(owner, "reads " + owner.replace('$', '.') + "." + e.getSimpleName() + ", which is library code");
                }
                return;
            }
            node.classes.add(owner);
            boolean ownStartUp = startUpCode && owner.equals(current.binaryName);
            if (ownStartUp) {
                return;
            }
            String name = simple(owner.replace('$', '.')) + "." + e.getSimpleName();
            if (!e.getModifiers().contains(Modifier.FINAL)) {
                effect("reads the shared field " + name + ", which can change");
            } else if (canChangeInside(e.asType())) {
                node.sharedReads.add(owner + "#" + e.getSimpleName());
            }
        }

        /** Whether an object of this type can change after it is made: arrays, collections, holders, project objects with setters. */
        private boolean canChangeInside(TypeMirror t) {
            if (t.getKind() == TypeKind.ARRAY) {
                return true;
            }
            if (!(t instanceof DeclaredType d) || !(d.asElement() instanceof TypeElement te)) {
                return false;
            }
            String name = binaryName(te);
            ClassInfo project = classes.get(name);
            if (project != null) {
                return project.mutableInstanceFields;
            }
            for (String holder : List.of("java.util.Collection", "java.util.Map", "java.lang.ThreadLocal",
                    "java.util.concurrent.atomic.AtomicReference", "java.lang.StringBuilder")) {
                TypeElement h = elements.getTypeElement(holder);
                if (h != null && types.isAssignable(types.erasure(t), types.erasure(h.asType()))) {
                    return true;
                }
            }
            return name.startsWith("java.util.concurrent.atomic.") || !isJdk(name);
        }

        // ---- calls

        @Override
        public Void visitMethodInvocation(MethodInvocationTree tree, Void unused) {
            Element e = element(tree.getMethodSelect());
            ExpressionTree receiver = tree.getMethodSelect() instanceof MemberSelectTree s ? s.getExpression() : null;
            if (e instanceof ExecutableElement method) {
                call(method, receiver, tree.getArguments());
            } else {
                unresolvedCall(tree, receiver);
            }
            return super.visitMethodInvocation(tree, unused);
        }

        /** A call the type checker cannot resolve, usually to a method Lombok writes in this same file. */
        private void unresolvedCall(MethodInvocationTree tree, ExpressionTree receiver) {
            String name = receiver == null ? tree.getMethodSelect().toString()
                    : ((MemberSelectTree) tree.getMethodSelect()).getIdentifier().toString();
            ClassInfo owner = null;
            if (receiver == null || receiver.toString().equals("this")) {
                owner = current;
            } else {
                TypeMirror t = type(receiver);
                if (t instanceof DeclaredType d && d.asElement() instanceof TypeElement te) {
                    owner = classes.get(binaryName(te));
                }
            }
            if (owner == null) {
                unseen(current.displayName(), "calls " + tree.getMethodSelect() + "(), which could not be resolved");
                return;
            }
            List<String> unknown = tree.getArguments().stream().map(a -> "?").toList();
            node.calls.add(new MethodRef(owner.binaryName, name, unknown, false));
        }

        private void call(ExecutableElement method, ExpressionTree receiver, List<? extends ExpressionTree> arguments) {
            String owner = ownerOf(method);
            String name = method.getSimpleName().toString();
            String shown = simple(owner.replace('$', '.')) + "." + name + "()";
            ClassInfo project = classes.get(owner);
            if (owner.isEmpty()) {
                return; // length of an array and similar
            }
            String simpleOwner = simple(owner.replace('$', '.'));
            if (!isJdk(owner) && MoneyScanner.isSideEffectType(simpleOwner)) {
                effect("calls " + shown + " (storage or external system)");
                return;
            }
            if (project != null) {
                if (method.getModifiers().contains(Modifier.STATIC)) {
                    node.classes.add(owner);
                }
                node.calls.add(ref(owner, method));
                return;
            }
            if (!isJdk(owner)) {
                unseen(owner, "calls " + shown + " in the library class " + owner.replace('$', '.'));
                return;
            }
            jdkCall(owner, name, shown, receiver, arguments);
        }

        private MethodRef ref(String owner, ExecutableElement method) {
            List<String> params = method.getParameters().stream().map(p -> simpleName(p.asType())).toList();
            return new MethodRef(owner, method.getSimpleName().toString(), params, false);
        }

        private static String simpleName(TypeMirror t) {
            return MethodFinding.simpleTypeName(t.toString().replaceAll("@[\\w.]+(\\([^)]*\\))?\\s*,?", ""));
        }

        private void jdkCall(String owner, String name, String shown, ExpressionTree receiver,
                             List<? extends ExpressionTree> arguments) {
            String pkg = owner.contains(".") ? owner.substring(0, owner.lastIndexOf('.')) : "";
            String cls = owner.substring(owner.lastIndexOf('.') + 1);
            if (pkg.equals("java.time") && CLOCK_OR_RANDOM.contains(name) || owner.equals("java.time.Year") && name.equals("now")
                    || pkg.startsWith("java.time") && name.equals("now")
                    || cls.equals("UUID") && name.equals("randomUUID") || cls.equals("Math") && name.equals("random")
                    || cls.equals("Collections") && name.equals("shuffle")) {
                effect("depends on the clock or randomness (" + shown + ")");
                return;
            }
            if (cls.equals("Locale") && (name.equals("getDefault") || name.equals("setDefault"))) {
                effect("depends on this machine's settings (" + shown + ")");
                return;
            }
            if (name.equals("hashCode") && cls.equals("Enum")) {
                effect("depends on a value that differs on every run (" + shown + ")");
                return;
            }
            if (owner.equals("java.lang.System") && name.equals("arraycopy") && arguments.size() == 5) {
                if (!isOwn(arguments.get(2))) {
                    effect("changes an array it did not make (" + shown + ")");
                }
                return;
            }
            boolean throwable = isThrowable(owner);
            if (throwable) {
                if (name.startsWith("print")) {
                    effect("performs input/output (" + shown + ")");
                }
                return;
            }
            boolean safe = switch (pkg) {
                case "java.math", "java.util.function", "java.util.stream", "java.util.regex", "java.nio.charset" -> true;
                case "java.lang" -> SAFE_LANG.contains(cls) && (!cls.equals("Class") || SAFE_CLASS_CALLS.contains(name))
                        && !Set.of("wait", "notify", "notifyAll").contains(name);
                case "java.util" -> SAFE_UTIL.contains(cls);
                case "java.util.concurrent" -> SAFE_CONCURRENT.contains(cls) && !cls.equals("TimeUnit");
                case "java.util.concurrent.atomic" -> true;
                default -> pkg.startsWith("java.time") || owner.equals("java.net.URI");
            };
            if (!safe) {
                boolean io = pkg.matches("java\\.(io|nio|net|sql|rmi)(\\..*)?|javax\\..*|java\\.util\\.logging|java\\.util\\.prefs")
                        || pkg.equals("java.lang") && Set.of("System", "Runtime", "Process", "ProcessBuilder", "Thread", "ThreadLocal",
                        "ClassLoader").contains(cls);
                if (io) {
                    effect("reads or changes something outside the calculation (" + shown + ")");
                } else {
                    unseen(owner, "calls " + shown + ", which RuleKeeper does not know to be safe");
                }
                return;
            }
            boolean changes = pkg.startsWith("java.util") && !pkg.equals("java.util.function") && !pkg.equals("java.util.stream")
                    && !pkg.equals("java.util.regex") && COLLECTION_CHANGES.contains(name)
                    && !cls.equals("Collections") && !cls.equals("Arrays") && !cls.startsWith("Optional")
                    || cls.matches("StringBuilder|StringBuffer") && TEXT_BUILDER_CHANGES.contains(name);
            if (changes && receiver != null && !isOwn(receiver)) {
                markChanged(element(strip(receiver)));
                effect("changes " + receiver + ", which it did not make (" + shown + ")");
                return;
            }
            boolean changesArgument = cls.equals("Collections") && Set.of("sort", "addAll", "reverse", "swap", "fill", "rotate", "copy", "replaceAll").contains(name)
                    || cls.equals("Arrays") && name.matches("(parallel)?(sort|setAll|fill|prefix|Sort|SetAll|Prefix)");
            if (changesArgument && !arguments.isEmpty() && !isOwn(arguments.get(0))) {
                effect("changes " + arguments.get(0) + ", which it did not make (" + shown + ")");
                return;
            }
            // JDK code may call toString, equals, hashCode or compareTo on what it is given
            for (ExpressionTree a : arguments) {
                usesObject(type(a), OBJECT_CALLS);
            }
            if (OBJECT_CALLS.contains(name) && receiver != null) {
                usesObject(type(receiver), Set.of(name));
            }
        }

        private boolean isThrowable(String binary) {
            TypeElement t = elements.getTypeElement(binary.replace('$', '.'));
            TypeElement throwable = elements.getTypeElement("java.lang.Throwable");
            return t != null && types.isSubtype(types.erasure(t.asType()), throwable.asType());
        }

        /** Records that JDK code calls these methods on an object of the given type. */
        private void usesObject(TypeMirror t, Set<String> names) {
            if (t == null || t.getKind().isPrimitive() || t.getKind() == TypeKind.NULL) {
                return;
            }
            if (t instanceof ArrayType a) {
                usesObject(a.getComponentType(), names);
                return;
            }
            if (!(t instanceof DeclaredType d) || !(d.asElement() instanceof TypeElement te)) {
                node.callsUnknownObject = true; // a type variable or similar
                return;
            }
            String name = binaryName(te);
            if (classes.containsKey(name)) {
                names.forEach(n -> objectCall(name, n, node.calls));
                for (ClassInfo sub : allSubclasses(classes.get(name))) {
                    names.forEach(n -> objectCall(sub.binaryName, n, node.calls));
                }
            } else if (Set.of("java.lang.Object", "java.lang.Comparable", "java.io.Serializable").contains(name)) {
                node.callsUnknownObject = true;
            }
            d.getTypeArguments().forEach(arg -> usesObject(arg, names));
        }

        @Override
        public Void visitBinary(BinaryTree tree, Void unused) {
            if (tree.getKind() == Tree.Kind.PLUS) {
                TypeMirror t = trees.getTypeMirror(getCurrentPath());
                if (t != null && t.toString().equals("java.lang.String")) {
                    usesObject(type(tree.getLeftOperand()), Set.of("toString"));
                    usesObject(type(tree.getRightOperand()), Set.of("toString"));
                }
            }
            return super.visitBinary(tree, unused);
        }

        @Override
        public Void visitNewClass(NewClassTree tree, Void unused) {
            TypeMirror made = type(tree.getIdentifier());
            if (!(made instanceof DeclaredType d) || !(d.asElement() instanceof TypeElement te)) {
                unseen(current.displayName(), "creates " + tree.getIdentifier() + ", which could not be resolved");
                return super.visitNewClass(tree, unused);
            }
            String owner = binaryName(te);
            Element constructor = trees.getElement(getCurrentPath());
            if (classes.containsKey(owner)) {
                node.classes.add(owner);
                if (te.getKind() != ElementKind.INTERFACE) {
                    if (tree.getClassBody() == null && constructor instanceof ExecutableElement c && ownerOf(c).equals(owner)) {
                        node.calls.add(ref(owner, c));
                    } else {
                        node.calls.add(new MethodRef(owner, "<init>", tree.getArguments().stream().map(a -> "?").toList(), false));
                    }
                }
                objectCall(owner, "getMessage", node.calls); // RuleKeeper records the message of an exception
                calledFromOutside(te);
            } else if (!isJdk(owner)) {
                unseen(owner, "creates " + owner.replace('$', '.') + ", a library class");
            } else {
                jdkNew(owner);
                tree.getArguments().forEach(a -> usesObject(type(a), OBJECT_CALLS));
            }
            return super.visitNewClass(tree, unused);
        }

        /**
         * A project object that is also a {@code Supplier}, {@code Comparator} or another type from outside the project can
         * be called through that type, where the call does not lead back here. So once one is made, each method it gives
         * such a type counts as called.
         */
        private void calledFromOutside(TypeElement made) {
            Set<String> called = new HashSet<>();
            Set<String> seen = new HashSet<>();
            Deque<TypeMirror> todo = new ArrayDeque<>(types.directSupertypes(made.asType()));
            while (!todo.isEmpty()) {
                TypeMirror t = todo.poll();
                if (!(t instanceof DeclaredType d) || !(d.asElement() instanceof TypeElement te) || !seen.add(binaryName(te))) {
                    continue;
                }
                todo.addAll(types.directSupertypes(t));
                if (!classes.containsKey(binaryName(te)) && !binaryName(te).equals("java.lang.Object")) {
                    te.getEnclosedElements().stream().filter(m -> m instanceof ExecutableElement).map(m -> (ExecutableElement) m)
                            .forEach(m -> called.add(m.getSimpleName() + "/" + m.getParameters().size()));
                }
            }
            if (called.isEmpty()) {
                return;
            }
            Deque<ClassInfo> own = new ArrayDeque<>(List.of(classes.get(binaryName(made))));
            Set<ClassInfo> visited = new HashSet<>();
            while (!own.isEmpty()) {
                ClassInfo c = own.poll();
                if (visited.add(c)) {
                    c.methods.stream().filter(m -> !m.isAbstract() && !m.name().equals("<init>")
                            && called.contains(m.name() + "/" + m.params().size())).forEach(node.calls::add);
                    c.supertypes.forEach(p -> own.addAll(bySimpleName.getOrDefault(p, List.of())));
                }
            }
        }

        private void jdkNew(String owner) {
            String pkg = owner.substring(0, Math.max(0, owner.lastIndexOf('.')));
            String cls = owner.substring(owner.lastIndexOf('.') + 1);
            if (isThrowable(owner)) {
                return;
            }
            if (Set.of("Random", "SecureRandom", "SplittableRandom", "Date", "GregorianCalendar", "Timer").contains(cls)) {
                effect("depends on the clock or randomness (new " + cls + ")");
            } else if (pkg.matches("java\\.(io|nio|net|sql|rmi)(\\..*)?|javax\\..*")
                    || pkg.equals("java.lang") && Set.of("Thread", "ProcessBuilder", "ThreadLocal").contains(cls)) {
                effect("reads or changes something outside the calculation (new " + cls + ")");
            } else if (!(pkg.equals("java.math") || pkg.equals("java.lang") && SAFE_LANG.contains(cls)
                    || pkg.equals("java.util") && SAFE_UTIL.contains(cls)
                    || pkg.equals("java.util.concurrent") && SAFE_CONCURRENT.contains(cls)
                    || pkg.equals("java.util.concurrent.atomic"))) {
                unseen(owner, "creates " + owner.replace('$', '.') + ", which RuleKeeper does not know to be safe");
            }
        }

        @Override
        public Void visitMemberReference(MemberReferenceTree tree, Void unused) {
            Element e = trees.getElement(getCurrentPath());
            if (e instanceof ExecutableElement method) {
                String owner = ownerOf(method);
                if (tree.getMode() == MemberReferenceTree.ReferenceMode.NEW) {
                    if (classes.containsKey(owner)) {
                        node.classes.add(owner);
                        node.calls.add(ref(owner, method));
                        calledFromOutside((TypeElement) method.getEnclosingElement());
                    } else if (isJdk(owner)) {
                        jdkNew(owner);
                    } else {
                        unseen(owner, "creates " + owner.replace('$', '.') + ", a library class");
                    }
                } else {
                    call(method, tree.getQualifierExpression(), List.of());
                }
            } else {
                unseen(current.displayName(), "uses " + tree + ", which could not be resolved");
            }
            return super.visitMemberReference(tree, unused);
        }

        @Override
        public Void visitEnhancedForLoop(EnhancedForLoopTree tree, Void unused) {
            TypeMirror t = type(tree.getExpression());
            if (t instanceof DeclaredType d && d.asElement() instanceof TypeElement te && classes.containsKey(binaryName(te))) {
                node.calls.add(new MethodRef(binaryName(te), "iterator", List.of(), false));
            }
            return super.visitEnhancedForLoop(tree, unused);
        }
    }

    private static boolean isJdk(String binaryName) {
        return binaryName.startsWith("java.") || binaryName.startsWith("javax.") || binaryName.startsWith("jdk.");
    }
}
