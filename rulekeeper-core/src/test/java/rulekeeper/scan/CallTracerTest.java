package rulekeeper.scan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import rulekeeper.scan.CallTracer.Kind;
import rulekeeper.scan.CallTracer.Problem;
import rulekeeper.types.Project;

/** Only code that cannot do harm may run, so most of these check that something is refused. */
class CallTracerTest {

    @TempDir
    Path dir;

    /** Traces {@code shop.Entry.run(BigDecimal)}, whose body is given, with other classes beside it. */
    private List<Problem> run(String body, String... others) throws Exception {
        String entry = """
                package shop;

                import java.math.BigDecimal;
                import java.util.*;
                import java.util.function.*;

                public class Entry {
                    public static Object run(BigDecimal amount) {
                        %s
                    }
                }
                """.formatted(body);
        return new Project(dir).add(entry).add(others).compile().tracer().trace("shop.Entry", "run", List.of("BigDecimal"));
    }

    private static void includes(Kind kind, String text, List<Problem> problems) {
        assertTrue(problems.stream().anyMatch(p -> p.kind() == kind && p.text().contains(text)), () -> "expected " + kind + " \"" + text
                + "\" in " + problems);
    }

    private static void only(Kind kind, String text, List<Problem> problems) {
        includes(kind, text, problems);
        assertEquals(java.util.Set.of(kind), problems.stream().map(Problem::kind).collect(Collectors.toSet()), problems::toString);
    }

    @Test
    void acceptsCodeThatOnlyCalculatesAcrossClasses() throws Exception {
        assertEquals(List.of(), run("return Money.of(\"EUR\", amount).plus(Money.of(\"EUR\", BigDecimal.ONE)).toString();", Project.MONEY));
    }

    @Test
    void acceptsChangesToObjectsTheCodeMadeItself() throws Exception {
        assertEquals(List.of(), run("""
                List<BigDecimal> parts = new ArrayList<>();
                parts.add(amount);
                BigDecimal[] all = new BigDecimal[1];
                all[0] = amount;
                Arrays.sort(all);
                StringBuilder text = new StringBuilder();
                text.append(parts).append(all[0]);
                return text.toString();"""));
    }

    @Test
    void refusesInputOutputInAnotherClass() throws Exception {
        only(Kind.EFFECT, "Audit.log() ", run("return Helper.fee(amount);", """
                package shop;
                class Helper {
                    static Object fee(java.math.BigDecimal a) { Audit.log(a); return a; }
                }
                """, """
                package shop;
                class Audit {
                    static void log(Object o) { System.out.println(o); }
                }
                """));
    }

    @Test
    void refusesTheClockRandomnessAndMachineSettings() throws Exception {
        only(Kind.EFFECT, "clock or randomness (LocalDate.now())", run("return Clock.today();", """
                package shop;
                class Clock {
                    static Object today() { return java.time.LocalDate.now(); }
                }
                """));
        only(Kind.EFFECT, "clock or randomness (Math.random())", run("return Math.random();"));
        includes(Kind.EFFECT, "clock or randomness (new Random)", run("return new Random().nextInt();"));
        only(Kind.EFFECT, "machine's settings", run("return Locale.getDefault();"));
        only(Kind.EFFECT, "System.currentTimeMillis()", run("return System.currentTimeMillis();"));
        only(Kind.EFFECT, "System.getProperty()", run("return System.getProperty(\"x\");"));
    }

    @Test
    void refusesSharedStateThatCanChange() throws Exception {
        String counter = """
                package shop;
                class Counter {
                    static int count;
                    private static final java.util.Map<String, Object> CACHE = new java.util.HashMap<>();
                    static int next() { return ++count; }
                    static int current() { return count; }
                    static Object cached(String k) { return CACHE.computeIfAbsent(k, x -> x); }
                    static Object look(String k) { return CACHE.get(k); }
                }
                """;
        only(Kind.EFFECT, "changes the shared field Counter.count", run("return Counter.next();", counter));
        only(Kind.EFFECT, "reads the shared field Counter.count, which can change", run("return Counter.current();", counter));
        includes(Kind.EFFECT, "changes CACHE, which it did not make", run("return Counter.cached(\"a\");", counter));
        only(Kind.UNSEEN, "reads the shared object Counter.CACHE, which Counter.cached() can change", run("return Counter.look(\"a\");", counter));
        includes(Kind.EFFECT, "ThreadLocal", run("return Tenant.CURRENT.get();", """
                package shop;
                class Tenant {
                    static final ThreadLocal<String> CURRENT = null;
                }
                """));
    }

    @Test
    void acceptsSharedConstantsNothingChanges() throws Exception {
        assertEquals(List.of(), run("return Rates.of(\"card\");", """
                package shop;
                import java.math.BigDecimal;
                import java.util.Map;
                class Rates {
                    private static final BigDecimal[] STEPS = {BigDecimal.ONE, BigDecimal.TEN};
                    static final Map<String, BigDecimal> BY_NAME = Map.of("card", new BigDecimal("0.02"));
                    static Object of(String name) { return BY_NAME.get(name).add(STEPS[0]); }
                }
                """));
    }

    @Test
    void refusesChangingAnObjectItWasGiven() throws Exception {
        String box = """
                package shop;
                class Box {
                    java.math.BigDecimal value;
                    final java.util.List<Object> items = new java.util.ArrayList<>();
                    void set(java.math.BigDecimal v) { this.value = v; }
                    static void fill(java.util.List<Object> list) { list.add(1); }
                    static void sort(Object[] a) { java.util.Arrays.sort(a); }
                    static void first(Object[] a) { a[0] = null; }
                }
                """;
        only(Kind.EFFECT, "changes the field 'value' of an object", run("Box b = new Box(); b.set(amount); return b.value;", box));
        only(Kind.EFFECT, "changes list, which it did not make", run("Box.fill(new ArrayList<>()); return 1;", box));
        only(Kind.EFFECT, "changes a, which it did not make", run("Box.sort(new Object[1]); return 1;", box));
        only(Kind.EFFECT, "changes an array it did not make", run("Box.first(new Object[1]); return 1;", box));
    }

    @Test
    void followsTheVersionOfAMethodInASubclass() throws Exception {
        only(Kind.EFFECT, "Loud.apply()", run("Rule r = amount.signum() > 0 ? new Rule() : new Loud(); return r.apply(amount);", """
                package shop;
                class Rule {
                    Object apply(Object o) { return o; }
                }
                """, """
                package shop;
                class Loud extends Rule {
                    @Override Object apply(Object o) { System.out.println(o); return o; }
                }
                """));
    }

    @Test
    void followsProjectObjectsCalledThroughJdkTypes() throws Exception {
        String supplier = """
                package shop;
                class Loud implements java.util.function.Supplier<Object> {
                    public Object get() { System.out.println("x"); return 1; }
                }
                """;
        only(Kind.EFFECT, "Loud.get()", run("Supplier<Object> s = new Loud(); return s.get();", supplier));
        only(Kind.EFFECT, "Loud.get()", run("return Optional.empty().orElseGet(new Loud());", supplier));
        only(Kind.EFFECT, "Entry.run()", run("Supplier<Object> s = () -> { System.out.println(1); return 1; }; return s.get();"));
        only(Kind.EFFECT, "Noisy.toString()", run("return \"\" + new Noisy();", """
                package shop;
                class Noisy {
                    @Override public String toString() { System.out.println(1); return "n"; }
                }
                """));
        includes(Kind.EFFECT, "Order.compare()", run("return Order.UP;", """
                package shop;
                enum Order implements java.util.Comparator<Object> {
                    UP;
                    public int compare(Object a, Object b) { System.out.println(1); return 0; }
                }
                """));
    }

    @Test
    void followsConstructorsOfParentsAndFieldValues() throws Exception {
        String parent = """
                package shop;
                class Parent {
                    Parent() { System.out.println("made"); }
                }
                """;
        only(Kind.EFFECT, "new Parent()", run("return new Child();", parent, "package shop;\nclass Child extends Parent {\n}\n"));
        only(Kind.EFFECT, "new Parent()", run("return new Child(1);", parent, "package shop;\nclass Child extends Parent {\n    Child(int i) { }\n}\n"));
        only(Kind.EFFECT, "Made field values", run("return new Made();", """
                package shop;
                class Made {
                    final long at = System.nanoTime();
                }
                """));
    }

    @Test
    void followsTheParentOfAConstructorLombokWrites() throws Exception {
        Project project = new Project(dir).add("""
                package shop;
                class Parent {
                    Parent() { System.out.println("made"); }
                }
                """, """
                package shop;
                class Child extends Parent {
                    final int size;
                    Child(int size) { this.size = size; }
                }
                """, """
                package shop;
                @interface AllArgsConstructor { }
                """, """
                package shop;
                public class Entry {
                    public static Object run(int size) { return new Child(size); }
                }
                """).compile();
        // the source as a developer writes it: the constructor exists only in the compiled class
        Project.write(project.src, "package shop;\n@AllArgsConstructor\nclass Child extends Parent {\n    final int size;\n}\n");
        only(Kind.EFFECT, "new Parent()", project.tracer().trace("shop.Entry", "run", List.of("int")));
    }

    @Test
    void reportsStartUpCodeByItsClass() throws Exception {
        List<Problem> problems = run("return Codes.first();", """
                package shop;
                class Codes {
                    private static final java.util.List<String> ALL = load();
                    private static java.util.List<String> load() { return new java.util.Scanner(System.in).tokens().toList(); }
                    static String first() { return ALL.get(0); }
                }
                """);
        only(Kind.START_UP, "shop.Codes runs code when it is first used", problems);
        assertEquals("shop.Codes", problems.get(0).subject());
    }

    @Test
    void neverAssumesCodeItCannotSeeIsSafe() throws Exception {
        Project project = new Project(dir).add("""
                package shop;
                public class Entry {
                    public static Object run(int x) { return lib.Vat.of(x); }
                    public static Object made(int x) { return new lib.Vat(); }
                    public static native Object nat(int x);
                }
                """).addLibrary("package lib;\npublic class Vat {\n    public static Object of(int x) { return x; }\n}\n").compile();
        CallTracer tracer = project.tracer();
        only(Kind.UNSEEN, "Vat.of() in the library class lib.Vat", tracer.trace("shop.Entry", "run", List.of("int")));
        assertEquals("lib.Vat", tracer.trace("shop.Entry", "run", List.of("int")).get(0).subject());
        only(Kind.UNSEEN, "creates lib.Vat, a library class", tracer.trace("shop.Entry", "made", List.of("int")));
        only(Kind.UNSEEN, "native code", tracer.trace("shop.Entry", "nat", List.of("int")));

        CallTracer withLibrary = new CallTracer(List.of(project.src, project.lib), project.classes.toString(), List.of());
        assertEquals(List.of(), withLibrary.trace("shop.Entry", "run", List.of("int")), "its source was given, so it can be followed");
    }

    @Test
    void refusesWhatItCannotResolve() throws Exception {
        Project project = new Project(dir).add("package shop;\npublic class Entry {\n    public static Object run(int x) { return x; }\n}\n").compile();
        Files.writeString(project.src.resolve("shop/Entry.java"),
                "package shop;\npublic class Entry {\n    public static Object run(int x) { return Missing.fee(x); }\n}\n");
        only(Kind.UNSEEN, "could not be resolved", project.tracer().trace("shop.Entry", "run", List.of("int")));
    }
}
