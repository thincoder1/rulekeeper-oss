package rulekeeper.scan;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

/**
 * The exact source text an AI rule proposer is allowed to see for one method: the method itself, the
 * field declarations of its class (where money constants usually live), and the methods of the same
 * class it calls, directly or through each other (so a method that only delegates to a private helper
 * can still be described). Nothing else from the codebase is included: no other classes, no callers.
 * Every line carries its line number so proposals can cite their sources.
 *
 * @param method    the method's lines, each as {@code "31| code"}
 * @param fields    the enclosing class's field declarations, same format
 * @param helpers   the same-class methods it calls, in file order, same format; empty if none
 * @param fileLines the whole file, used only to check citations locally (never sent anywhere)
 */
public record MethodSource(String method, String fields, String helpers, List<String> fileLines) {

    /** Reads the method that {@code finding} describes from {@code sourceRoot}. */
    public static MethodSource of(Path sourceRoot, MethodFinding finding) throws IOException {
        Path file = sourceRoot.resolve(finding.sourceFile());
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("A JDK is required to read sources (a JRE has no Java parser).");
        }
        try (StandardJavaFileManager fm = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            Iterable<? extends JavaFileObject> units = fm.getJavaFileObjectsFromPaths(List.of(file));
            JavacTask task = (JavacTask) compiler.getTask(null, fm, d -> { }, List.of("-proc:none"), null, units);
            SourcePositions positions = Trees.instance(task).getSourcePositions();
            for (CompilationUnitTree unit : task.parse()) {
                MethodSource[] found = new MethodSource[1];
                new TreeScanner<Void, ClassTree>() {
                    @Override
                    public Void visitClass(ClassTree node, ClassTree enclosing) {
                        return super.visitClass(node, node);
                    }

                    @Override
                    public Void visitMethod(MethodTree node, ClassTree enclosing) {
                        if (found[0] == null && node.getName().contentEquals(finding.methodName())
                                && line(unit, positions.getStartPosition(unit, node)) == finding.line()) {
                            String method = numbered(lines, line(unit, positions.getStartPosition(unit, node)),
                                    line(unit, positions.getEndPosition(unit, node)));
                            StringBuilder fields = new StringBuilder();
                            for (Tree member : enclosing.getMembers()) {
                                if (member instanceof VariableTree) {
                                    fields.append(numbered(lines, line(unit, positions.getStartPosition(unit, member)),
                                            line(unit, positions.getEndPosition(unit, member))));
                                }
                            }
                            String helpers = helpers(node, enclosing, unit, positions, lines);
                            found[0] = new MethodSource(method, fields.toString(), helpers, List.copyOf(lines));
                        }
                        return null;
                    }
                }.scan(unit, null);
                if (found[0] != null) {
                    return found[0];
                }
            }
        }
        throw new IOException("Method " + finding.id() + " not found at " + finding.sourceFile() + ":" + finding.line());
    }

    /** Line where the method ends (its closing brace). */
    public int lastLine() {
        String[] rows = method.split("\n");
        String last = rows[rows.length - 1];
        return Integer.parseInt(last.substring(0, last.indexOf('|')));
    }

    /**
     * Whether {@code line} exists in the file and contains {@code quote} (ignoring surrounding spaces).
     * Used to check that every source an AI cites is real.
     */
    public boolean quotes(int line, String quote) {
        String q = quote.strip();
        return line >= 1 && line <= fileLines.size() && !q.isEmpty() && fileLines.get(line - 1).contains(q);
    }

    /** Same-class methods reachable from {@code start} through unqualified or {@code this.} calls, in file order. */
    private static String helpers(MethodTree start, ClassTree enclosing, CompilationUnitTree unit,
                                  SourcePositions positions, List<String> lines) {
        TreeMap<Long, MethodTree> reached = new TreeMap<>();
        Deque<MethodTree> todo = new ArrayDeque<>(List.of(start));
        Set<MethodTree> seen = new java.util.HashSet<>(List.of(start));
        while (!todo.isEmpty()) {
            for (String name : calledNames(todo.pop())) {
                for (Tree member : enclosing.getMembers()) {
                    if (member instanceof MethodTree m && m.getName().contentEquals(name) && seen.add(m)) {
                        reached.put(positions.getStartPosition(unit, m), m);
                        todo.push(m);
                    }
                }
            }
        }
        StringBuilder out = new StringBuilder();
        for (MethodTree m : reached.values()) {
            out.append(numbered(lines, line(unit, positions.getStartPosition(unit, m)),
                    line(unit, positions.getEndPosition(unit, m))));
        }
        return out.toString();
    }

    private static List<String> calledNames(MethodTree method) {
        List<String> names = new ArrayList<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
                if (call.getMethodSelect() instanceof IdentifierTree id) {
                    names.add(id.getName().toString());
                } else if (call.getMethodSelect() instanceof MemberSelectTree select
                        && select.getExpression() instanceof IdentifierTree target
                        && target.getName().contentEquals("this")) {
                    names.add(select.getIdentifier().toString());
                }
                return super.visitMethodInvocation(call, unused);
            }

            @Override
            public Void visitClass(ClassTree node, Void unused) {
                return null; // calls inside local or anonymous classes are not calls of this class's methods
            }
        }.scan(method.getBody(), null);
        return names;
    }

    private static int line(CompilationUnitTree unit, long position) {
        return (int) unit.getLineMap().getLineNumber(position);
    }

    private static String numbered(List<String> lines, int from, int to) {
        List<String> out = new ArrayList<>();
        for (int i = from; i <= to && i <= lines.size(); i++) {
            out.add(i + "| " + lines.get(i - 1));
        }
        return String.join("\n", out) + "\n";
    }
}
