package rulekeeper.types;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import rulekeeper.scan.MethodFinding;

/**
 * How a project's own value types (such as {@code Money}) are built, so that methods using them can be run.
 *
 * <p>Written by the project, usually as {@code rulekeeper-types.yaml}, in the same small YAML subset as rule files:
 *
 * <pre>
 * types:
 *   - type: "org.joda.money.Money"
 *     build: "of(CurrencyUnit currency, BigDecimal amount)"
 *     values: {amount: ["1.00", "2.50"]}
 *     show: "toString()"
 *     amount: "getAmount()"
 * vouched:
 *   - code: "org.joda.money.CurrencyUnit"
 *     by: "Ana"
 *     at: "2026-12-23"
 *     reason: "Loads its currency list from its own jar"
 * </pre>
 *
 * <p>{@code build} names one public constructor or static factory. It is a signature, not an expression, so the file
 * holds no code. Unknown keys are rejected rather than ignored.
 */
public record TypesFile(String name, List<ValueType> types, List<Vouch> vouches) {

    /** No declared types: only plain inputs such as BigDecimal can be generated. */
    public static final TypesFile NONE = new TypesFile("", List.of(), List.of());

    /** One part of a value type: a parameter of its constructor or factory. */
    public record Part(String type, String name) {

        public String simpleType() {
            return MethodFinding.simpleTypeName(type);
        }
    }

    /**
     * How to build one type.
     *
     * @param type    full class name, with dots for nested classes
     * @param factory static factory method, or empty for a constructor
     * @param parts   parameters of the constructor or factory
     * @param values  values to try for a part, instead of the usual boundary values
     * @param show    method without parameters whose result is recorded for this type
     * @param amount  method without parameters that gives the amount as a number, or empty
     */
    public record ValueType(String type, String factory, List<Part> parts, Map<String, List<String>> values,
                            String show, String amount) {

        public String simpleName() {
            return type.substring(type.lastIndexOf('.') + 1);
        }

        /** For reports: {@code Money.of(CurrencyUnit currency, BigDecimal amount)}. */
        public String signature() {
            List<String> p = parts.stream().map(x -> x.type() + " " + x.name()).toList();
            return (factory.isEmpty() ? "new " + simpleName() : simpleName() + "." + factory) + "(" + String.join(", ", p) + ")";
        }
    }

    /**
     * A person's word that code RuleKeeper could not follow, or a class's start-up code, is safe to run.
     *
     * @param code full class name, with dots for nested classes
     */
    public record Vouch(String code, String by, String at, String reason) {
    }

    /** How one input of a method is put together from plain values. */
    public sealed interface Shape {

        /** The plain values this input is made of, in order. */
        List<Leaf> leaves();
    }

    /**
     * A plain value, such as a BigDecimal: one column in the recorded examples.
     *
     * @param key        column name, such as {@code price.amount}
     * @param simpleType type without package
     * @param values     values to try, or null for the usual boundary values
     * @param tie        leaves with the same tie usually get the same value (both amounts in EUR), or null
     */
    public record Leaf(String key, String simpleType, List<String> values, String tie) implements Shape {

        @Override
        public List<Leaf> leaves() {
            return List.of(this);
        }
    }

    /** A declared type built from its parts. */
    public record Built(ValueType type, List<Shape> parts) implements Shape {

        @Override
        public List<Leaf> leaves() {
            return parts.stream().flatMap(p -> p.leaves().stream()).toList();
        }
    }

    /** The object a method is called on, in column names. */
    public static final String RECEIVER = "this";

    public ValueType bySimpleName(String simpleName) {
        return types.stream().filter(t -> t.simpleName().equals(simpleName)).findFirst().orElse(null);
    }

    public ValueType byBinaryName(String binaryName) {
        String dotted = binaryName.replace('$', '.');
        return types.stream().filter(t -> t.type().equals(dotted)).findFirst().orElse(null);
    }

    /** How the object the method is called on is built, or null if its class is not declared (or the method is static). */
    public Shape receiver(MethodFinding finding) {
        ValueType own = finding.isStatic() ? null : byBinaryName(finding.binaryClassName());
        return own == null ? null : built(RECEIVER, own, null);
    }

    /** How each parameter is built, in order. */
    public List<Shape> parameters(MethodFinding finding) {
        List<Shape> shapes = finding.params().stream().map(p -> shape(p.name(), p.type().contains("[") || p.type().contains("...")
                ? p.type() : p.simpleType(), null)).toList();
        Shape receiver = receiver(finding);
        return shapes.stream().map(s -> s instanceof Built b && b.parts().size() == 1
                && (contains(receiver, b.type()) || shapes.stream().anyMatch(o -> contains(o, b.type()))) ? startAtSecondValue(b) : s).toList();
    }

    /** Whether the input has the given type inside it, as a Money has a currency. */
    private static boolean contains(Shape shape, ValueType type) {
        return shape instanceof Built b && b.parts().stream().anyMatch(p -> p instanceof Built inner
                && (inner.type().equals(type) || contains(inner, type)));
    }

    /**
     * A currency passed next to a Money usually means "to this other currency". Starting it at another value than the
     * Money's own keeps "cannot convert to the same currency" from hiding everything else the method does.
     */
    private static Shape startAtSecondValue(Built shape) {
        if (!(shape.parts().get(0) instanceof Leaf leaf) || leaf.values() == null || leaf.values().size() < 2) {
            return shape;
        }
        List<String> values = new ArrayList<>(leaf.values().subList(1, leaf.values().size()));
        values.add(leaf.values().get(0));
        return new Built(shape.type(), List.of(new Leaf(leaf.key(), leaf.simpleType(), List.copyOf(values), leaf.tie())));
    }

    /** Column names of the method's recorded inputs: the receiver's parts first, then each parameter's. */
    public List<String> inputNames(MethodFinding finding) {
        List<String> names = new ArrayList<>();
        Shape receiver = receiver(finding);
        if (receiver != null) {
            receiver.leaves().forEach(l -> names.add(l.key()));
        }
        parameters(finding).forEach(s -> s.leaves().forEach(l -> names.add(l.key())));
        return names;
    }

    /** Whether the method takes, returns or is called on a declared type. */
    public boolean usedBy(MethodFinding finding) {
        return receiver(finding) != null || returned(finding) != null
                || parameters(finding).stream().anyMatch(Built.class::isInstance);
    }

    /** The declared type the method returns, or null. */
    public ValueType returned(MethodFinding finding) {
        return finding.returnType().contains("[") || finding.returnType().contains("<") ? null
                : bySimpleName(MethodFinding.simpleTypeName(finding.returnType()));
    }

    private Shape shape(String key, String simpleType, String tie) {
        ValueType declared = bySimpleName(simpleType);
        return declared == null ? new Leaf(key, simpleType, null, tie) : built(key, declared, tie);
    }

    private Shape built(String key, ValueType type, String tie) {
        List<Shape> parts = new ArrayList<>();
        for (Part part : type.parts()) {
            // a type with one part is shown as one column: price.currency, not price.currency.code
            String partKey = type.parts().size() == 1 ? key : key + "." + part.name();
            ValueType declared = bySimpleName(part.simpleType());
            if (declared != null) {
                parts.add(built(partKey, declared, tie == null ? declared.type() : tie + "/" + part.name()));
            } else {
                // text inside a larger type is a code, such as the currency of a Money: keep it the same in every Money
                boolean code = part.simpleType().equals("String") && type.parts().size() > 1;
                parts.add(new Leaf(partKey, part.simpleType(), type.values().get(part.name()),
                        tie != null ? tie + "/" + part.name() : code ? type.type() + "/" + part.name() : null));
            }
        }
        return new Built(type, List.copyOf(parts));
    }

    // ---------------------------------------------------------------- reading the file

    /** A types file that does not follow the fixed format. */
    public static final class FormatException extends IllegalArgumentException {

        FormatException(String message) {
            super(message);
        }
    }

    public static TypesFile read(Path file) throws IOException {
        return parse(Files.readString(file, StandardCharsets.UTF_8), file.getFileName().toString());
    }

    private static final Pattern BUILD = Pattern.compile("(new\\s+)?(\\w+)\\s*\\(([^()]*)\\)");
    private static final Pattern PART = Pattern.compile("([\\w.]+)\\s+(\\w+)");
    private static final Pattern NO_ARGS_CALL = Pattern.compile("(\\w+)\\s*\\(\\s*\\)");
    private static final Pattern CLASS_NAME = Pattern.compile("\\w+(\\.\\w+)*");

    public static TypesFile parse(String text, String name) {
        int[] line = new int[1];
        YamlValues yaml = new YamlValues(m -> new FormatException(name + " line " + line[0] + ": " + m));
        List<ValueType> types = new ArrayList<>();
        List<Vouch> vouches = new ArrayList<>();
        String section = null;
        Map<String, String> item = null;
        int itemLine = 0;
        String[] lines = text.split("\r?\n", -1);
        for (int i = 0; i <= lines.length; i++) {
            String raw = i < lines.length ? lines[i] : "end:";
            String trimmed = raw.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            boolean top = !Character.isWhitespace(raw.charAt(0));
            if (item != null && (top || trimmed.startsWith("- "))) {
                line[0] = itemLine;
                if (section.equals("types")) {
                    types.add(valueType(item, yaml, name + " line " + itemLine));
                } else {
                    vouches.add(vouch(item, yaml, name + " line " + itemLine));
                }
                item = null;
            }
            line[0] = i + 1;
            if (i == lines.length) {
                break;
            }
            if (top) {
                String key = YamlValues.stripComment(trimmed);
                if (!key.equals("types:") && !key.equals("vouched:")) {
                    throw new FormatException(name + " line " + line[0] + ": expected \"types:\" or \"vouched:\"");
                }
                section = key.substring(0, key.length() - 1);
                continue;
            }
            if (section == null) {
                throw new FormatException(name + " line " + line[0] + ": unexpected indented line");
            }
            if (trimmed.startsWith("- ")) {
                item = new LinkedHashMap<>();
                itemLine = i + 1;
                trimmed = trimmed.substring(2).trim();
            }
            int colon = trimmed.indexOf(':');
            if (item == null || colon < 0) {
                throw new FormatException(name + " line " + line[0] + ": expected \"- key: value\" or \"key: value\"");
            }
            String key = trimmed.substring(0, colon).trim();
            List<String> allowed = section.equals("types") ? List.of("type", "build", "values", "show", "amount")
                    : List.of("code", "by", "at", "reason");
            if (!allowed.contains(key)) {
                throw new FormatException(name + " line " + line[0] + ": unknown key \"" + key + "\" (allowed: "
                        + String.join(", ", allowed) + ")");
            }
            String value = trimmed.substring(colon + 1);
            if (item.put(key, key.equals("values") ? value : yaml.scalar(value)) != null) {
                throw new FormatException(name + " line " + line[0] + ": \"" + key + "\" appears twice");
            }
            if (key.equals("values")) {
                yaml.mapOfLists(value); // reports a mistake with the right line number
            }
        }
        TypesFile file = new TypesFile(name, List.copyOf(types), List.copyOf(vouches));
        file.check();
        return file;
    }

    private static ValueType valueType(Map<String, String> item, YamlValues yaml, String where) {
        String type = item.getOrDefault("type", "");
        if (!CLASS_NAME.matcher(type).matches()) {
            throw new FormatException(where + ": type must be a full class name, for example \"com.example.Money\"");
        }
        String simple = type.substring(type.lastIndexOf('.') + 1);
        Matcher build = BUILD.matcher(item.getOrDefault("build", "").trim());
        if (!build.matches()) {
            throw new FormatException(where + ": build must name one constructor or static factory with its parameters, "
                    + "for example \"new " + simple + "(String code)\" or \"of(String code)\"");
        }
        boolean constructor = build.group(1) != null;
        if (constructor && !build.group(2).equals(simple)) {
            throw new FormatException(where + ": build makes a " + build.group(2) + ", but the type is " + simple);
        }
        List<Part> parts = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (String p : build.group(3).isBlank() ? new String[0] : build.group(3).split(",")) {
            Matcher part = PART.matcher(p.trim());
            if (!part.matches() || !names.add(part.group(2))) {
                throw new FormatException(where + ": \"" + p.trim() + "\" in build must be a type and a name used once, "
                        + "for example \"BigDecimal amount\"");
            }
            parts.add(new Part(part.group(1), part.group(2)));
        }
        if (parts.isEmpty()) {
            throw new FormatException(where + ": build needs at least one parameter");
        }
        Map<String, List<String>> values = item.containsKey("values") ? yaml.mapOfLists(item.get("values")) : Map.of();
        for (Map.Entry<String, List<String>> v : values.entrySet()) {
            if (!names.contains(v.getKey())) {
                throw new FormatException(where + ": values names \"" + v.getKey() + "\", which is not a parameter in build");
            }
            if (v.getValue().isEmpty()) {
                throw new FormatException(where + ": values for \"" + v.getKey() + "\" are empty");
            }
        }
        return new ValueType(type, constructor ? "" : build.group(2), List.copyOf(parts), values,
                call(item.getOrDefault("show", "toString()"), "show", where), call(item.getOrDefault("amount", ""), "amount", where));
    }

    private static String call(String text, String key, String where) {
        if (text.isBlank() && key.equals("amount")) {
            return "";
        }
        Matcher m = NO_ARGS_CALL.matcher(text.trim());
        if (!m.matches()) {
            throw new FormatException(where + ": " + key + " must name a method without parameters, for example \"getAmount()\"");
        }
        return m.group(1);
    }

    private static Vouch vouch(Map<String, String> item, YamlValues yaml, String where) {
        for (String key : List.of("code", "by", "at", "reason")) {
            if (item.getOrDefault(key, "").isBlank()) {
                throw new FormatException(where + ": vouched code needs code, by, at and reason; " + key + " is missing");
            }
        }
        return new Vouch(item.get("code"), item.get("by"), item.get("at"), item.get("reason"));
    }

    private void check() {
        Set<String> names = new HashSet<>();
        for (ValueType t : types) {
            if (!names.add(t.simpleName())) {
                throw new FormatException(name + ": two declared types are called " + t.simpleName()
                        + "; only one class of each name can be declared");
            }
        }
        for (ValueType t : types) {
            for (Part p : t.parts()) {
                boolean declared = bySimpleName(p.simpleType()) != null;
                if (declared && t.values().containsKey(p.name())) {
                    throw new FormatException(name + ": values for " + t.simpleName() + "." + p.name() + " belong in the entry for "
                            + p.simpleType());
                }
                if (p.simpleType().equals("String") && !t.values().containsKey(p.name())) {
                    throw new FormatException(name + ": " + t.simpleName() + " needs values for the text \"" + p.name()
                            + "\", for example values: {" + p.name() + ": [\"EUR\", \"JPY\"]}");
                }
            }
            checkNotInsideItself(t, new ArrayList<>());
        }
    }

    private void checkNotInsideItself(ValueType t, List<String> path) {
        if (path.contains(t.type())) {
            throw new FormatException(name + ": " + t.simpleName() + " is built from itself");
        }
        path.add(t.type());
        for (Part p : t.parts()) {
            ValueType next = bySimpleName(p.simpleType());
            if (next != null) {
                checkNotInsideItself(next, path);
            }
        }
        path.remove(path.size() - 1);
    }
}
