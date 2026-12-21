package rulekeeper.sample;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import rulekeeper.scan.MethodFinding;

/**
 * Runs pure money methods on boundary inputs and records what they return.
 *
 * <p>Only methods the scanner classed as {@link MethodFinding.Category#PURE_CALCULATION} are run.
 * Everything else is reported as skipped with a reason, so coverage is never overstated.
 * No AI is involved: outputs are computed by the code itself.
 */
public final class BehaviorSampler {

    private final ClassLoader loader;
    private final int maxCases;

    public BehaviorSampler(ClassLoader loader, int maxCases) {
        this.loader = loader;
        this.maxCases = maxCases;
    }

    public List<ExampleTable> sampleAll(List<MethodFinding> findings) {
        List<ExampleTable> tables = new ArrayList<>();
        for (MethodFinding finding : findings) {
            try {
                tables.add(sample(finding));
            } catch (RuntimeException | LinkageError e) {
                // One method must never stop the whole run: report it as not run, with the reason.
                tables.add(ExampleTable.skipped(finding, "not run: sampling failed (" + e + ")"));
            }
        }
        return tables;
    }

    public ExampleTable sample(MethodFinding finding) {
        if (finding.category() != MethodFinding.Category.PURE_CALCULATION) {
            return ExampleTable.skipped(finding, finding.category() == MethodFinding.Category.SIDE_EFFECTS
                    ? "not run: touches state or external systems"
                    : "not run: depends on the clock or randomness");
        }
        Class<?> type;
        try {
            type = Class.forName(finding.binaryClassName(), false, loader);
        } catch (ClassNotFoundException | LinkageError e) {
            return ExampleTable.skipped(finding, "not run: compiled class not found (build the project first)");
        }
        Method method = findMethod(type, finding);
        if (method == null) {
            return ExampleTable.skipped(finding, "not run: compiled method not found (source and classes out of sync?)");
        }
        List<Class<?>> parameterTypes = Arrays.asList(method.getParameterTypes());
        String unsupported = InputGenerator.unsupported(parameterTypes);
        if (unsupported != null) {
            return ExampleTable.skipped(finding, "not run: no input generator for parameter type " + unsupported);
        }
        Object target = null;
        if (!Modifier.isStatic(method.getModifiers())) {
            if (!finding.classHasNoArgConstructor()) {
                return ExampleTable.skipped(finding, "not run: needs an object that cannot be created without arguments");
            }
            try {
                Constructor<?> constructor = type.getDeclaredConstructor();
                constructor.setAccessible(true);
                target = constructor.newInstance();
            } catch (ReflectiveOperationException | RuntimeException e) {
                return ExampleTable.skipped(finding, "not run: could not create " + type.getSimpleName() + " (" + e + ")");
            }
        }
        method.setAccessible(true);

        List<String> headers = new ArrayList<>();
        finding.params().forEach(p -> headers.add(p.name()));
        headers.add("result");

        List<List<String>> rows = new ArrayList<>();
        for (List<Object> inputs : InputGenerator.cases(finding.params(), parameterTypes, finding.decimalLiterals(), maxCases)) {
            List<String> row = new ArrayList<>();
            inputs.forEach(value -> row.add(format(value)));
            row.add(invoke(method, target, inputs));
            rows.add(List.copyOf(row));
        }
        return new ExampleTable(finding, List.copyOf(headers), List.copyOf(rows), null);
    }

    private static String invoke(Method method, Object target, List<Object> inputs) {
        Object result;
        try {
            result = method.invoke(target, inputs.toArray());
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            String message = cause.getMessage();
            return "throws " + cause.getClass().getSimpleName() + (message == null ? "" : ": " + message);
        } catch (IllegalAccessException e) {
            return "error: " + e.getMessage();
        }
        try {
            return format(result);
        } catch (RuntimeException e) {
            return "result cannot be printed: " + e.getClass().getSimpleName();
        }
    }

    static String format(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        return value.toString();
    }

    private static Method findMethod(Class<?> type, MethodFinding finding) {
        for (Method candidate : type.getDeclaredMethods()) {
            if (!candidate.getName().equals(finding.methodName()) || candidate.isSynthetic()
                    || candidate.getParameterCount() != finding.params().size()) {
                continue;
            }
            boolean matches = true;
            Class<?>[] types = candidate.getParameterTypes();
            for (int i = 0; i < types.length; i++) {
                if (!types[i].getSimpleName().equals(finding.params().get(i).simpleType())) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return candidate;
            }
        }
        return null;
    }
}
