package rulekeeper.scan;

import java.util.List;
import java.util.stream.Collectors;

/**
 * One method that contains money logic, as found by {@link MoneyScanner}.
 *
 * @param sourceFile        path of the source file, relative to the scanned root
 * @param line              line where the method starts
 * @param binaryClassName   class name as the JVM knows it (nested classes use {@code $})
 * @param methodName        method name
 * @param params            declared parameters
 * @param returnType        declared return type as written in source
 * @param isStatic          whether the method is static
 * @param isPrivate         whether the method is private (generated checks cannot call it directly)
 * @param classHasNoArgConstructor whether the class can be created without arguments
 * @param category          whether the method is safe to run for examples
 * @param moneySignals      why the method counts as money logic (BigDecimal, RoundingMode.HALF_UP, ...)
 * @param reasons           why the method is not pure, if it is not
 * @param warnings          risky patterns worth a human look (for example money in a double)
 * @param decimalLiterals   decimal constants the method uses, used as boundary inputs by the sampler
 */
public record MethodFinding(
        String sourceFile,
        int line,
        String binaryClassName,
        String methodName,
        List<Param> params,
        String returnType,
        boolean isStatic,
        boolean isPrivate,
        boolean classHasNoArgConstructor,
        Category category,
        List<String> moneySignals,
        List<String> reasons,
        List<String> warnings,
        List<String> decimalLiterals) {

    /** A declared method parameter. */
    public record Param(String type, String name) {

        /** Type without package, generics or array brackets, for example {@code BigDecimal}. */
        public String simpleType() {
            return MethodFinding.simpleTypeName(type);
        }
    }

    /** How safe a method is to run when collecting examples. */
    public enum Category {
        /** Uses only its inputs and constants: safe to run on generated inputs. */
        PURE_CALCULATION,
        /** Reads or writes state, storage, network or console: never run automatically. */
        SIDE_EFFECTS,
        /** Depends on the clock or randomness: running it twice may give different answers. */
        NONDETERMINISTIC
    }

    /** Stable identifier such as {@code minibank.money.FeeCalculator.wireTransferFee(BigDecimal)}. */
    public String id() {
        String types = params.stream().map(Param::simpleType).collect(Collectors.joining(","));
        return binaryClassName + "." + methodName + "(" + types + ")";
    }

    /** Class name with nested classes separated by dots, for display. */
    public String displayClassName() {
        return binaryClassName.replace('$', '.');
    }

    /** Identifier that is safe to use as a file name. */
    public String fileSafeId() {
        return id().replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /** A type without its package, generics or array brackets. */
    public static String simpleTypeName(String type) {
        String withoutGenerics = type.replaceAll("<.*>", "").replace("[]", "").replace("...", "").trim();
        int dot = withoutGenerics.lastIndexOf('.');
        return dot >= 0 ? withoutGenerics.substring(dot + 1) : withoutGenerics;
    }
}
