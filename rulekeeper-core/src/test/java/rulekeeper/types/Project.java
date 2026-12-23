package rulekeeper.types;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.tools.ToolProvider;

import rulekeeper.sample.BehaviorSampler;
import rulekeeper.sample.ExampleTable;
import rulekeeper.sample.ValueTypes;
import rulekeeper.scan.CallTracer;
import rulekeeper.scan.MoneyScanner;

/** A small project for tests: sources in {@code src} (scanned) and {@code lib} (compiled only), classes in {@code classes}. */
public final class Project {

    /** An ordinary value type: refuses more than two decimals, does its arithmetic in one currency. */
    public static final String MONEY = """
            package shop;

            import java.math.BigDecimal;
            import java.math.RoundingMode;

            public final class Money {
                private final String currency;
                private final BigDecimal amount;

                private Money(String currency, BigDecimal amount) {
                    this.currency = currency;
                    this.amount = amount;
                }

                public static Money of(String currency, BigDecimal amount) {
                    if (amount.scale() > 2) {
                        throw new ArithmeticException("too many decimals");
                    }
                    return new Money(currency, amount.setScale(2));
                }

                public Money plus(Money other) {
                    if (!currency.equals(other.currency)) {
                        throw new IllegalArgumentException("currencies differ");
                    }
                    BigDecimal sum = amount.add(other.amount);
                    return new Money(currency, sum);
                }

                public BigDecimal getAmount() {
                    return amount;
                }

                public String getCurrency() {
                    return currency;
                }

                @Override
                public String toString() {
                    return currency + " " + amount;
                }
            }
            """;

    public static final String FEES = """
            package shop;

            import java.math.BigDecimal;
            import java.math.RoundingMode;

            public class Fees {
                public Money cardFee(Money price, BigDecimal rate) {
                    BigDecimal fee = price.getAmount().multiply(rate).setScale(2, RoundingMode.HALF_UP);
                    return Money.of(price.getCurrency(), fee.max(new BigDecimal("0.30")));
                }
            }
            """;

    public static final String TYPES = """
            types:
              - type: "shop.Money"
                build: "of(String currency, BigDecimal amount)"
                values: {currency: ["EUR", "USD"]}
                show: "toString()"
                amount: "getAmount()"
            """;

    public final Path root;
    public final Path src;
    public final Path lib;
    public final Path classes;

    public Project(Path root) throws Exception {
        this.root = root;
        this.src = Files.createDirectories(root.resolve("src"));
        this.lib = Files.createDirectories(root.resolve("lib"));
        this.classes = Files.createDirectories(root.resolve("classes"));
    }

    /** Adds a source file. The file name comes from the first public type (or the first type) in it. */
    public Project add(String... sources) throws Exception {
        for (String s : sources) {
            write(src, s);
        }
        return this;
    }

    public Project addLibrary(String source) throws Exception {
        write(lib, source);
        return this;
    }

    public static Path write(Path folder, String source) throws Exception {
        java.util.regex.Matcher pkg = java.util.regex.Pattern.compile("package ([\\w.]+);").matcher(source);
        java.util.regex.Matcher type = java.util.regex.Pattern
                .compile("(?m)^(?:public )?(?:final |abstract )*(?:class|interface|enum|record|@interface) (\\w+)").matcher(source);
        if (!pkg.find() || !type.find()) {
            throw new IllegalArgumentException("no package or type in " + source);
        }
        Path file = folder.resolve(pkg.group(1).replace('.', '/')).resolve(type.group(1) + ".java");
        Files.createDirectories(file.getParent());
        return Files.writeString(file, source);
    }

    public Project compile() throws Exception {
        List<String> args = new ArrayList<>(List.of("-nowarn", "-proc:none", "-d", classes.toString()));
        for (Path folder : List.of(src, lib)) {
            try (var walk = Files.walk(folder)) {
                walk.filter(p -> p.toString().endsWith(".java")).map(Path::toString).forEach(args::add);
            }
        }
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)));
        return this;
    }

    public CallTracer tracer(String... inputClasses) throws Exception {
        return new CallTracer(List.of(src), classes + File.pathSeparator + System.getProperty("java.class.path"), List.of(inputClasses));
    }

    public URLClassLoader loader() throws Exception {
        return new URLClassLoader(new URL[] {classes.toUri().toURL()}, Project.class.getClassLoader());
    }

    public List<ExampleTable> sample(String typesFile) throws Exception {
        return sample(TypesFile.parse(typesFile, "rulekeeper-types.yaml"));
    }

    public List<ExampleTable> sampleWithoutTypes() throws Exception {
        return sample(TypesFile.NONE);
    }

    private List<ExampleTable> sample(TypesFile file) throws Exception {
        try (URLClassLoader loader = loader()) {
            ValueTypes types = new ValueTypes(file, loader, tracer(ValueTypes.binaryNames(file, loader).toArray(String[]::new)));
            return new BehaviorSampler(loader, 60, types).sampleAll(new MoneyScanner().scan(src));
        }
    }

    public List<ValueTypes.Status> statuses(String typesFile) throws Exception {
        TypesFile file = TypesFile.parse(typesFile, "rulekeeper-types.yaml");
        try (URLClassLoader loader = loader()) {
            return new ValueTypes(file, loader, tracer(ValueTypes.binaryNames(file, loader).toArray(String[]::new))).statuses();
        }
    }
}
