package rulekeeper.scan;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

/**
 * The exact source text an AI rule proposer is allowed to see for one method: the method itself and
 * the field declarations of its class (where money constants usually live). Nothing else from the
 * codebase is included. Every line carries its line number so proposals can cite their sources.
 *
 * @param method    the method's lines, each as {@code "31| code"}
 * @param fields    the enclosing class's field declarations, same format
 * @param fileLines the whole file, used only to check citations locally (never sent anywhere)
 */
public record MethodSource(String method, String fields, List<String> fileLines) {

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
                            found[0] = new MethodSource(method, fields.toString(), List.copyOf(lines));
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

    /**
     * Whether {@code line} exists in the file and contains {@code quote} (ignoring surrounding spaces).
     * Used to check that every source an AI cites is real.
     */
    public boolean quotes(int line, String quote) {
        String q = quote.strip();
        return line >= 1 && line <= fileLines.size() && !q.isEmpty() && fileLines.get(line - 1).contains(q);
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
