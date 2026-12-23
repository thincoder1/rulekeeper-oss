package rulekeeper.scan;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.lang.model.element.Modifier;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

/**
 * Finds methods that contain money logic and decides whether each one is safe to run.
 *
 * <p>Uses only the parser that ships with the JDK ({@code jdk.compiler}), so it needs no
 * third-party libraries and never runs or compiles the code it reads. No AI is involved.
 */
public final class MoneyScanner {

    private static final Pattern MONEY_NAME = Pattern.compile(
            "(?i).*(rate|fee|interest|amount|balance|principal|payment|price|tax|charge|cost|apr|apy|yield).*");

    private static final List<String> SIDE_EFFECT_TYPE_SUFFIXES = List.of(
            "Repository", "Repo", "Dao", "DAO", "Client", "Template", "Gateway", "Publisher", "Sender",
            "Producer", "EntityManager", "Session", "Connection", "Writer", "OutputStream", "Socket",
            "Channel", "Queue", "Cache",
            // Services and handlers are other components: what they do (often storage reads) is not visible here,
            // so a call to one is never treated as pure.
            "Service", "Handler");

    /** Whether a class name says it stores data or talks to another system. */
    static boolean isSideEffectType(String simpleName) {
        return SIDE_EFFECT_TYPE_SUFFIXES.stream().anyMatch(simpleName::endsWith);
    }

    private static final Set<String> NONDETERMINISTIC_CALLS = Set.of(
            "LocalDate.now", "LocalDateTime.now", "LocalTime.now", "Instant.now", "ZonedDateTime.now",
            "OffsetDateTime.now", "YearMonth.now", "Year.now", "System.currentTimeMillis", "System.nanoTime",
            "Math.random", "UUID.randomUUID", "ThreadLocalRandom.current");

    private static final Set<String> IO_RECEIVERS = Set.of(
            "System.out", "System.err", "Files", "Paths", "HttpClient", "Runtime.getRuntime()");

    /** Types whose {@code add} and the like return a new value, so calling them on a field changes nothing. */
    private static final Set<String> UNCHANGEABLE_TYPES = Set.of("BigDecimal", "BigInteger", "String");

    private static final Set<String> MUTATOR_METHODS = Set.of(
            "put", "putAll", "putIfAbsent", "add", "addAll", "remove", "removeIf", "clear", "set", "offer",
            "push", "poll", "pop", "merge", "compute", "computeIfAbsent", "computeIfPresent", "replace",
            "incrementAndGet", "getAndIncrement", "addAndGet", "decrementAndGet");

    /** Scans every {@code .java} file under {@code sourceRoot}. Results are sorted by file and line. */
    public List<MethodFinding> scan(Path sourceRoot) throws IOException {
        sourceRoot = sourceRoot.toAbsolutePath().normalize();
        List<Path> files;
        try (Stream<Path> walk = Files.walk(sourceRoot)) {
            files = walk.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        }
        if (files.isEmpty()) {
            return List.of();
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("A JDK is required to scan sources (a JRE has no Java parser).");
        }
        List<MethodFinding> findings = new ArrayList<>();
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            Iterable<? extends JavaFileObject> units = fileManager.getJavaFileObjectsFromPaths(files);
            JavacTask task = (JavacTask) compiler.getTask(null, fileManager, diagnostic -> { }, List.of("-proc:none"), null, units);
            SourcePositions positions = Trees.instance(task).getSourcePositions();
            for (CompilationUnitTree unit : task.parse()) {
                String packageName = unit.getPackageName() == null ? "" : unit.getPackageName().toString();
                Path file = Path.of(unit.getSourceFile().toUri()).toAbsolutePath().normalize();
                String relative = sourceRoot.relativize(file).toString().replace('\\', '/');
                for (Tree type : unit.getTypeDecls()) {
                    if (type instanceof ClassTree classTree) {
                        String prefix = packageName.isEmpty() ? "" : packageName + ".";
                        scanClass(classTree, prefix + classTree.getSimpleName(), unit, relative, positions, findings);
                    }
                }
            }
        }
        return findings;
    }

    private void scanClass(ClassTree classTree, String binaryName, CompilationUnitTree unit, String file,
                           SourcePositions positions, List<MethodFinding> findings) {
        boolean isRecord = classTree.getKind() == Tree.Kind.RECORD;
        boolean isEnum = classTree.getKind() == Tree.Kind.ENUM;
        Map<String, FieldInfo> fields = new HashMap<>();
        boolean hasExplicitConstructor = false;
        boolean hasNoArgConstructor = false;

        for (Tree member : classTree.getMembers()) {
            if (member instanceof VariableTree field) {
                Set<Modifier> flags = field.getModifiers().getFlags();
                boolean immutable = flags.contains(Modifier.FINAL) || isRecord || isEnum;
                String literal = decimalLiteralOf(field.getInitializer());
                fields.put(field.getName().toString(), new FieldInfo(typeOf(field), immutable, literal));
            } else if (member instanceof MethodTree method && method.getName().contentEquals("<init>")) {
                hasExplicitConstructor = true;
                // A private no-argument constructor is usually there for serialization or a framework:
                // an object made through it is half-initialized, so it does not count.
                if (method.getParameters().isEmpty() && !method.getModifiers().getFlags().contains(Modifier.PRIVATE)) {
                    hasNoArgConstructor = true;
                }
            }
        }
        // Lombok writes constructors at compile time; the parser only sees the annotation.
        for (var annotation : classTree.getModifiers().getAnnotations()) {
            String name = MethodFinding.simpleTypeName(annotation.getAnnotationType().toString());
            if (name.equals("RequiredArgsConstructor") || name.equals("AllArgsConstructor")) {
                hasExplicitConstructor = true;
            } else if (name.equals("NoArgsConstructor") && !annotation.toString().contains("PRIVATE")) {
                hasExplicitConstructor = true;
                hasNoArgConstructor = true;
            }
        }
        boolean canCreate = !isRecord && !isEnum && (!hasExplicitConstructor || hasNoArgConstructor)
                && !classTree.getModifiers().getFlags().contains(Modifier.ABSTRACT)
                && classTree.getKind() == Tree.Kind.CLASS;

        Map<String, String> selfEffects = sideEffectingSelfMethods(classTree, fields);
        Map<String, Set<String>> selfRounding = roundingBySelfMethod(classTree, fields);

        for (Tree member : classTree.getMembers()) {
            if (member instanceof ClassTree nested) {
                scanClass(nested, binaryName + "$" + nested.getSimpleName(), unit, file, positions, findings);
            } else if (member instanceof MethodTree method
                    && !method.getName().contentEquals("<init>") && method.getBody() != null) {
                MethodFinding finding = analyzeMethod(method, binaryName, fields, canCreate, selfEffects, selfRounding,
                        unit, file, positions);
                if (finding != null) {
                    findings.add(finding);
                }
            }
        }
    }

    /**
     * Names of methods in this class that change state or touch external systems, directly or through other methods
     * of the same class, with the reason. A call to a setter the source does not declare (for example one Lombok
     * writes) also counts. Overloads share a name and are judged together, which errs on the safe side.
     */
    private static Map<String, String> sideEffectingSelfMethods(ClassTree classTree, Map<String, FieldInfo> fields) {
        Map<String, Set<String>> calls = new HashMap<>();
        Map<String, String> effects = new HashMap<>();
        for (Tree member : classTree.getMembers()) {
            if (member instanceof MethodTree method && method.getBody() != null
                    && !method.getName().contentEquals("<init>")) {
                MethodVisitor visitor = visit(method, fields);
                String name = method.getName().toString();
                calls.computeIfAbsent(name, k -> new LinkedHashSet<>()).addAll(visitor.selfCalls);
                if (!visitor.sideEffects.isEmpty()) {
                    effects.putIfAbsent(name, visitor.sideEffects.iterator().next());
                }
            }
        }
        for (Set<String> called : calls.values()) {
            for (String c : called) {
                if (!calls.containsKey(c) && SETTER.matcher(c).matches()) {
                    effects.putIfAbsent(c, "sets a property of the object");
                }
            }
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Map.Entry<String, Set<String>> e : calls.entrySet()) {
                if (effects.containsKey(e.getKey())) {
                    continue;
                }
                for (String c : e.getValue()) {
                    if (effects.containsKey(c)) {
                        effects.put(e.getKey(), "calls " + c + "()");
                        changed = true;
                        break;
                    }
                }
            }
        }
        return effects;
    }

    private static final Pattern SETTER = Pattern.compile("set[A-Z].*");

    /**
     * Rounding modes each method of this class uses, directly or through other methods of the same class, so that a
     * rule's rounding can be checked when the rounding happens in a helper.
     */
    private static Map<String, Set<String>> roundingBySelfMethod(ClassTree classTree, Map<String, FieldInfo> fields) {
        Map<String, Set<String>> calls = new HashMap<>();
        Map<String, Set<String>> modes = new HashMap<>();
        for (Tree member : classTree.getMembers()) {
            if (member instanceof MethodTree method && method.getBody() != null
                    && !method.getName().contentEquals("<init>")) {
                MethodVisitor visitor = visit(method, fields);
                String name = method.getName().toString();
                calls.computeIfAbsent(name, k -> new LinkedHashSet<>()).addAll(visitor.selfCalls);
                Set<String> own = modes.computeIfAbsent(name, k -> new java.util.TreeSet<>());
                visitor.signals.stream().filter(s -> s.startsWith("RoundingMode.")).forEach(own::add);
            }
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Map.Entry<String, Set<String>> e : calls.entrySet()) {
                Set<String> own = modes.get(e.getKey());
                for (String c : e.getValue()) {
                    Set<String> theirs = modes.get(c);
                    if (theirs != null && !c.equals(e.getKey()) && own.addAll(theirs)) {
                        changed = true;
                    }
                }
            }
        }
        return modes;
    }

    private static MethodVisitor visit(MethodTree method, Map<String, FieldInfo> fields) {
        MethodVisitor visitor = new MethodVisitor(fields);
        for (VariableTree p : method.getParameters()) {
            visitor.locals.put(p.getName().toString(), typeOf(p));
        }
        visitor.scan(method.getBody(), null);
        return visitor;
    }

    private MethodFinding analyzeMethod(MethodTree method, String binaryName, Map<String, FieldInfo> fields,
                                        boolean canCreate, Map<String, String> selfEffects,
                                        Map<String, Set<String>> selfRounding,
                                        CompilationUnitTree unit, String file, SourcePositions positions) {
        List<MethodFinding.Param> params = new ArrayList<>();
        for (VariableTree p : method.getParameters()) {
            params.add(new MethodFinding.Param(typeOf(p), p.getName().toString()));
        }
        String returnType = method.getReturnType() == null ? "void" : method.getReturnType().toString();
        MethodVisitor visitor = visit(method, fields);
        for (String called : visitor.selfCalls) {
            String effect = selfEffects.get(called);
            if (effect != null) {
                visitor.sideEffects.add("calls " + called + "() in the same class, which "
                        + (effect.startsWith("calls ") ? "in turn " : "") + effect);
            }
        }

        Set<String> signals = new LinkedHashSet<>();
        if (mentionsBigDecimal(returnType) || params.stream().anyMatch(p -> mentionsBigDecimal(p.type()))) {
            signals.add("BigDecimal");
        }
        signals.addAll(visitor.signals);
        if (!signals.isEmpty()) {
            for (String called : visitor.selfCalls) {
                for (String mode : selfRounding.getOrDefault(called, Set.of())) {
                    if (!signals.contains(mode)) {
                        signals.add(mode + " via " + called + "()");
                    }
                }
            }
        }

        Set<String> warnings = new LinkedHashSet<>();
        boolean moneyName = MONEY_NAME.matcher(method.getName()).matches()
                || params.stream().anyMatch(p -> MONEY_NAME.matcher(p.name()).matches());
        boolean usesBinaryFloat = isBinaryFloat(returnType) || params.stream().anyMatch(p -> isBinaryFloat(p.type()));
        if (moneyName && usesBinaryFloat) {
            signals.add("money name with double/float");
            warnings.add("Money held in double or float: binary floating point cannot represent cents exactly. Use BigDecimal.");
        }
        if (!visitor.floatMoney.isEmpty()) {
            signals.add("money converted to double/float");
            warnings.add("Money calculated in double or float (" + String.join("; ", visitor.floatMoney)
                    + "): binary floating point cannot represent cents exactly. Use BigDecimal.");
        }
        if (signals.isEmpty()) {
            return null;
        }

        MethodFinding.Category category;
        if (!visitor.sideEffects.isEmpty()) {
            category = MethodFinding.Category.SIDE_EFFECTS;
        } else if (!visitor.nondeterminism.isEmpty()) {
            category = MethodFinding.Category.NONDETERMINISTIC;
        } else {
            category = MethodFinding.Category.PURE_CALCULATION;
        }
        List<String> reasons = new ArrayList<>(visitor.sideEffects);
        reasons.addAll(visitor.nondeterminism);

        long start = positions.getStartPosition(unit, method);
        int line = (int) unit.getLineMap().getLineNumber(start);
        boolean isStatic = method.getModifiers().getFlags().contains(Modifier.STATIC);
        boolean isPrivate = method.getModifiers().getFlags().contains(Modifier.PRIVATE);
        return new MethodFinding(file, line, binaryName, method.getName().toString(), List.copyOf(params), returnType,
                isStatic, isPrivate, canCreate, category, List.copyOf(signals), List.copyOf(reasons), List.copyOf(warnings),
                List.copyOf(visitor.literals));
    }

    private static boolean mentionsBigDecimal(String type) {
        return type.contains("BigDecimal");
    }

    private static boolean mentionsBigDecimalType(String type) {
        return type != null && MethodFinding.simpleTypeName(type).equals("BigDecimal");
    }

    private static boolean isBinaryFloat(String type) {
        String t = MethodFinding.simpleTypeName(type);
        return t.equals("double") || t.equals("float") || t.equals("Double") || t.equals("Float");
    }

    private static String typeOf(VariableTree variable) {
        if (variable.getType() != null) {
            return variable.getType().toString();
        }
        if (variable.getInitializer() instanceof NewClassTree created) {
            return created.getIdentifier().toString();
        }
        return "var";
    }

    /** Returns the decimal value of {@code new BigDecimal("1.23")} or {@code BigDecimal.valueOf(5)}, else null. */
    static String decimalLiteralOf(ExpressionTree expression) {
        if (expression instanceof NewClassTree created
                && MethodFinding.simpleTypeName(created.getIdentifier().toString()).equals("BigDecimal")
                && created.getArguments().size() == 1
                && created.getArguments().get(0) instanceof LiteralTree literal) {
            return normalize(literal.getValue());
        }
        if (expression instanceof MethodInvocationTree call
                && call.getMethodSelect() instanceof MemberSelectTree select
                && select.getExpression().toString().endsWith("BigDecimal")
                && select.getIdentifier().contentEquals("valueOf")
                && call.getArguments().size() == 1
                && call.getArguments().get(0) instanceof LiteralTree literal) {
            return normalize(literal.getValue());
        }
        return null;
    }

    private static String normalize(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return new BigDecimal(value.toString()).toPlainString();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private record FieldInfo(String type, boolean immutable, String decimalLiteral) {
    }

    /** Walks one method body and records money signals, side effects and nondeterminism. */
    private static final class MethodVisitor extends TreeScanner<Void, Void> {

        private final Map<String, FieldInfo> fields;
        private final Map<String, String> locals = new HashMap<>();
        private final Set<String> signals = new LinkedHashSet<>();
        private final Set<String> sideEffects = new LinkedHashSet<>();
        private final Set<String> nondeterminism = new LinkedHashSet<>();
        private final Set<String> literals = new LinkedHashSet<>();
        /** Methods of the same class this method calls (unqualified or through {@code this}). */
        private final Set<String> selfCalls = new LinkedHashSet<>();
        /** Money turned into binary floating point inside the method body. */
        private final Set<String> floatMoney = new LinkedHashSet<>();
        private final Set<String> reportedFieldReads = new HashSet<>();

        MethodVisitor(Map<String, FieldInfo> fields) {
            this.fields = fields;
        }

        @Override
        public Void visitVariable(VariableTree node, Void unused) {
            locals.put(node.getName().toString(), typeOf(node));
            if (typeOf(node).contains("BigDecimal")) {
                signals.add("BigDecimal");
            }
            if (isBinaryFloat(typeOf(node)) && MONEY_NAME.matcher(node.getName()).matches()) {
                floatMoney.add("local variable '" + node.getName() + "' is " + MethodFinding.simpleTypeName(typeOf(node)));
            }
            return super.visitVariable(node, unused);
        }

        @Override
        public Void visitNewClass(NewClassTree node, Void unused) {
            String created = MethodFinding.simpleTypeName(node.getIdentifier().toString());
            if (created.equals("BigDecimal")) {
                signals.add("BigDecimal");
                addLiteral(decimalLiteralOf(node));
            } else if (created.equals("Random") || created.equals("SecureRandom")) {
                nondeterminism.add("creates a random number generator (new " + created + ")");
            } else if (created.equals("MathContext")) {
                signals.add("MathContext");
            }
            return super.visitNewClass(node, unused);
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree node, Void unused) {
            String target = node.getExpression().toString();
            if (target.equals("RoundingMode") || target.endsWith(".RoundingMode")) {
                signals.add("RoundingMode." + node.getIdentifier());
            } else if (target.equals("BigDecimal") || target.endsWith(".BigDecimal")) {
                signals.add("BigDecimal");
            }
            return super.visitMemberSelect(node, unused);
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
            if (node.getMethodSelect() instanceof IdentifierTree id) {
                selfCalls.add(id.getName().toString());
            } else if (node.getMethodSelect() instanceof MemberSelectTree self
                    && self.getExpression().toString().equals("this")) {
                selfCalls.add(self.getIdentifier().toString());
            }
            if (node.getMethodSelect() instanceof MemberSelectTree select) {
                String receiver = select.getExpression().toString();
                String name = select.getIdentifier().toString();
                if (NONDETERMINISTIC_CALLS.contains(simpleReceiver(receiver) + "." + name)) {
                    nondeterminism.add("reads the clock or randomness (" + simpleReceiver(receiver) + "." + name + "())");
                }
                if ((name.equals("doubleValue") || name.equals("floatValue"))
                        && mentionsBigDecimalType(resolveType(select.getExpression()))) {
                    floatMoney.add("BigDecimal '" + receiver + "' converted with " + name + "()");
                }
                if (name.equals("setScale") && !node.getArguments().isEmpty()) {
                    signals.add("setScale(" + node.getArguments().get(0) + ")");
                }
                addLiteral(decimalLiteralOf(node));
                if (IO_RECEIVERS.contains(receiver)) {
                    sideEffects.add("performs input/output (" + receiver + "." + name + ")");
                }
                String receiverType = resolveType(select.getExpression());
                if (receiverType != null) {
                    String simple = MethodFinding.simpleTypeName(receiverType);
                    if (isSideEffectType(simple)) {
                        sideEffects.add("calls " + simple + "." + name + "() (storage or external system)");
                    }
                }
                String field = fieldName(select.getExpression());
                if (field != null && MUTATOR_METHODS.contains(name)
                        && (receiverType == null || !UNCHANGEABLE_TYPES.contains(MethodFinding.simpleTypeName(receiverType)))) {
                    sideEffects.add("modifies field '" + field + "' (" + name + ")");
                }
            }
            return super.visitMethodInvocation(node, unused);
        }

        @Override
        public Void visitAssignment(AssignmentTree node, Void unused) {
            recordFieldWrite(node.getVariable());
            return super.visitAssignment(node, unused);
        }

        @Override
        public Void visitCompoundAssignment(CompoundAssignmentTree node, Void unused) {
            recordFieldWrite(node.getVariable());
            return super.visitCompoundAssignment(node, unused);
        }

        @Override
        public Void visitUnary(UnaryTree node, Void unused) {
            Tree.Kind kind = node.getKind();
            if (kind == Tree.Kind.POSTFIX_INCREMENT || kind == Tree.Kind.PREFIX_INCREMENT
                    || kind == Tree.Kind.POSTFIX_DECREMENT || kind == Tree.Kind.PREFIX_DECREMENT) {
                recordFieldWrite(node.getExpression());
            }
            return super.visitUnary(node, unused);
        }

        @Override
        public Void visitIdentifier(IdentifierTree node, Void unused) {
            String name = node.getName().toString();
            FieldInfo field = locals.containsKey(name) ? null : fields.get(name);
            if (field != null) {
                addLiteral(field.decimalLiteral());
                if (!field.immutable() && reportedFieldReads.add(name)) {
                    sideEffects.add("reads mutable field '" + name + "' (result depends on object state)");
                }
            }
            return super.visitIdentifier(node, unused);
        }

        private void recordFieldWrite(ExpressionTree target) {
            String field = fieldName(target);
            if (field != null) {
                sideEffects.add("writes field '" + field + "'");
            }
        }

        private String fieldName(ExpressionTree expression) {
            if (expression instanceof IdentifierTree id) {
                String name = id.getName().toString();
                return !locals.containsKey(name) && fields.containsKey(name) ? name : null;
            }
            if (expression instanceof MemberSelectTree select && select.getExpression().toString().equals("this")) {
                String name = select.getIdentifier().toString();
                return fields.containsKey(name) ? name : null;
            }
            return null;
        }

        private String resolveType(ExpressionTree expression) {
            if (expression instanceof IdentifierTree id) {
                String name = id.getName().toString();
                if (locals.containsKey(name)) {
                    return locals.get(name);
                }
                FieldInfo field = fields.get(name);
                return field == null ? null : field.type();
            }
            if (expression instanceof MemberSelectTree select && select.getExpression().toString().equals("this")) {
                FieldInfo field = fields.get(select.getIdentifier().toString());
                return field == null ? null : field.type();
            }
            return null;
        }

        private void addLiteral(String literal) {
            if (literal != null) {
                literals.add(literal);
            }
        }

        private static String simpleReceiver(String receiver) {
            int dot = receiver.lastIndexOf('.');
            return dot >= 0 ? receiver.substring(dot + 1) : receiver;
        }
    }
}
