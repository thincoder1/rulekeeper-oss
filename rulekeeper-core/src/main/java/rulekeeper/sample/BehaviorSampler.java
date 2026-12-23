package rulekeeper.sample;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import rulekeeper.scan.MethodFinding;
import rulekeeper.types.TypesFile;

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
    private final ValueTypes types;

    public BehaviorSampler(ClassLoader loader, int maxCases) {
        this(loader, maxCases, ValueTypes.NONE);
    }

    /** @param types the project's declared types, so that methods using them can be run */
    public BehaviorSampler(ClassLoader loader, int maxCases, ValueTypes types) {
        this.loader = loader;
        this.types = types;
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
        TypesFile file = types.file();
        List<TypesFile.Shape> shapes = new ArrayList<>(file.parameters(finding));
        Class<?>[] parameterTypes = method.getParameterTypes();
        for (int i = 0; i < parameterTypes.length; i++) {
            boolean declared = shapes.get(i) instanceof TypesFile.Built built && types.classOf(built.type()) == parameterTypes[i];
            if (!declared && InputGenerator.unsupported(List.of(parameterTypes[i])) != null) {
                return ExampleTable.skipped(finding, "not run: no input generator for parameter type " + parameterTypes[i].getSimpleName());
            }
        }
        boolean isStatic = Modifier.isStatic(method.getModifiers());
        TypesFile.Shape receiver = file.receiver(finding);
        Constructor<?> constructor = null;
        if (!isStatic && receiver == null) {
            if (!finding.classHasNoArgConstructor()) {
                return ExampleTable.skipped(finding, "not run: needs an object that cannot be created without arguments");
            }
            try {
                constructor = type.getDeclaredConstructor();
            } catch (NoSuchMethodException e) {
                return ExampleTable.skipped(finding, "not run: could not create " + type.getSimpleName() + " (" + e + ")");
            }
        }
        Set<TypesFile.Vouch> vouches = new LinkedHashSet<>();
        if (file != TypesFile.NONE) { // with a types file, every method is followed, also those with plain inputs
            String refusal = types.refusal(finding, method, constructor, vouches);
            if (refusal != null) {
                return ExampleTable.skipped(finding, "not run: " + refusal);
            }
        }
        if (constructor != null) {
            try {
                constructor.setAccessible(true);
                constructor.newInstance();
            } catch (ReflectiveOperationException | RuntimeException e) {
                return ExampleTable.skipped(finding, "not run: could not create " + type.getSimpleName() + " (" + e + ")");
            }
        }
        method.setAccessible(true);

        List<InputGenerator.Input> columns = new ArrayList<>();
        if (receiver != null) {
            addColumns(columns, receiver, type);
        }
        for (int i = 0; i < parameterTypes.length; i++) {
            addColumns(columns, shapes.get(i), parameterTypes[i]);
        }
        List<String> headers = new ArrayList<>(columns.stream().map(InputGenerator.Input::name).toList());
        headers.add("result");

        Call call = new Call(finding, method, constructor, receiver, shapes);
        InputGenerator.Cases cases = InputGenerator.cases(columns, finding.decimalLiterals(), maxCases);
        List<List<String>> rows = new ArrayList<>();
        List<String> amounts = new ArrayList<>();
        Map<String, Integer> refused = new TreeMap<>();
        for (List<Object> inputs : cases.rows()) {
            Outcome outcome;
            Outcome again;
            try {
                outcome = call.run(inputs);
                again = call.run(inputs);
            } catch (ValueTypes.RefusedValues e) {
                refused.merge(e.by(), 1, Integer::sum);
                continue;
            }
            if (outcome.changedInputs()) {
                return ExampleTable.skipped(finding, "run, but not recorded: it changed the objects it was given, so it is not a pure calculation");
            }
            if (outcome.address()) {
                return ExampleTable.skipped(finding, "run, but not recorded: its result (" + method.getReturnType().getSimpleName()
                        + ") prints as a memory address, which differs on every run");
            }
            if (!outcome.equals(again)) {
                return ExampleTable.skipped(finding, "run, but not recorded: the same inputs gave different results");
            }
            List<String> row = new ArrayList<>();
            inputs.forEach(value -> row.add(format(value)));
            row.add(outcome.text());
            rows.add(List.copyOf(row));
            amounts.add(outcome.amount());
        }
        List<String> notes = new ArrayList<>();
        refused.forEach((by, count) -> notes.add(count + (count == 1 ? " input was" : " inputs were") + " left out because "
                + by + " refused the values"));
        if (rows.isEmpty()) {
            return ExampleTable.skipped(finding, "not run: " + String.join("; ", notes));
        }
        if (cases.dropped() > 0 && file != TypesFile.NONE) {
            notes.add(cases.dropped() + " boundary inputs did not fit under the limit of " + maxCases + " (raise --max-cases to try them)");
        }
        vouches.forEach(v -> notes.add("relies on " + v.by() + " vouching for " + v.code() + " on " + v.at() + ": " + v.reason()));
        boolean hasAmounts = amounts.stream().anyMatch(a -> !a.isEmpty());
        return new ExampleTable(finding, List.copyOf(headers), List.copyOf(rows), null,
                hasAmounts ? List.copyOf(amounts) : List.of(), List.copyOf(notes));
    }

    private void addColumns(List<InputGenerator.Input> columns, TypesFile.Shape shape, Class<?> declared) {
        List<Class<?>> leafTypes = types.leafTypes(shape, declared);
        for (int i = 0; i < leafTypes.size(); i++) {
            TypesFile.Leaf leaf = shape.leaves().get(i);
            columns.add(new InputGenerator.Input(leaf.key(), leafTypes.get(i), leaf.values(), leaf.tie()));
        }
    }

    /** What one call gave: its result as text, and the amount if the result's type declares one. */
    private record Outcome(String text, String amount, boolean address, boolean changedInputs) {
    }

    /** Runs one method. Every run gets new objects, so no run can affect the next. */
    private final class Call {
        private final MethodFinding finding;
        private final Method method;
        private final Constructor<?> constructor;
        private final TypesFile.Shape receiver;
        private final List<TypesFile.Shape> shapes;
        private final TypesFile.ValueType returned;

        private Call(MethodFinding finding, Method method, Constructor<?> constructor, TypesFile.Shape receiver,
                     List<TypesFile.Shape> shapes) {
            this.finding = finding;
            this.method = method;
            this.constructor = constructor;
            this.receiver = receiver;
            this.shapes = shapes;
            this.returned = types.returned(finding, method);
        }

        private Outcome run(List<Object> inputs) throws ValueTypes.RefusedValues {
            Iterator<Object> leaves = inputs.iterator();
            Object target = null;
            if (receiver != null) {
                target = types.build(receiver, leaves);
            } else if (constructor != null) {
                try {
                    target = constructor.newInstance();
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("could not create " + finding.displayClassName() + ": " + e, e);
                }
            }
            List<Object> arguments = new ArrayList<>();
            for (TypesFile.Shape shape : shapes) {
                arguments.add(types.build(shape, leaves));
            }
            String before = ObjectState.of(target) + ObjectState.of(arguments);
            Object result;
            try {
                result = method.invoke(target, arguments.toArray());
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause();
                String message = cause.getMessage();
                return new Outcome("throws " + cause.getClass().getSimpleName() + (message == null ? "" : ": " + message), "",
                        false, !before.equals(ObjectState.of(target) + ObjectState.of(arguments)));
            } catch (IllegalAccessException e) {
                return new Outcome("error: " + e.getMessage(), "", false, false);
            }
            boolean changed = !before.equals(ObjectState.of(target) + ObjectState.of(arguments));
            try {
                if (returned != null && result != null) {
                    Object amount = types.amount(returned, result);
                    return new Outcome(format(types.show(returned, result)), amount == null ? "" : format(amount), false, changed);
                }
                return new Outcome(format(result), "", ObjectState.printsAsAddress(result), changed);
            } catch (RuntimeException e) {
                return new Outcome("result cannot be printed: " + e.getClass().getSimpleName(), "", false, changed);
            } catch (InvocationTargetException e) {
                return new Outcome("result cannot be printed: " + e.getCause().getClass().getSimpleName(), "", false, changed);
            } catch (ReflectiveOperationException e) {
                return new Outcome("result cannot be printed: " + e.getClass().getSimpleName(), "", false, changed);
            }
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
