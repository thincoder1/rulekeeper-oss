package rulekeeper.sample;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import rulekeeper.scan.MethodFinding;

/**
 * Builds deterministic test inputs that sit on the boundaries where money bugs hide:
 * half-cent ties, zero and negative amounts, fee thresholds and caps, leap days.
 *
 * <p>Strategy: every candidate value of every parameter is tried at least once while the other
 * parameters stay at a typical value. Remaining slots, up to the cap, are filled with an even
 * spread of mixed combinations. The same inputs always produce the same cases, in the same order.
 */
public final class InputGenerator {

    private static final Pattern RATE_NAME = Pattern.compile("(?i).*(rate|percent|pct|apr|apy|yield).*");
    private static final Pattern TERM_NAME = Pattern.compile("(?i).*(month|year|term|period|day|count|installment).*");

    /** Amounts chosen to hit rounding ties, sign changes, common thresholds and very large values. */
    static final List<String> MONEY_VALUES = List.of(
            "-10.005", "-5.01", "-5.00", "-4.99", "-0.01", "0", "0.005", "0.01", "0.015", "1.00", "10.005",
            "999.995", "1000.00", "1001.00", "2501.00", "9999.99", "10000.00", "10000.01", "1000000.00");

    static final List<String> RATE_VALUES = List.of("0", "0.01", "0.25", "4.93", "5.00", "19.99");

    static final List<Integer> TERM_VALUES = List.of(-1, 0, 1, 2, 12, 30, 60, 360);

    static final List<Integer> INT_VALUES = List.of(-1, 0, 1, 2, 10, 100);

    /** Leap day, the days around it, and year ends: where day-count bugs show up. */
    static final List<LocalDate> DATE_VALUES = List.of(
            LocalDate.of(2024, 2, 28), LocalDate.of(2024, 2, 29), LocalDate.of(2024, 3, 1),
            LocalDate.of(2024, 12, 31), LocalDate.of(2025, 1, 1), LocalDate.of(2025, 6, 30));

    /**
     * One input column.
     *
     * @param name   column name; its last part gives hints ("rate", "months", ...)
     * @param values values to try as text, or null for the usual boundary values
     * @param tie    columns with the same tie usually move together, or null
     */
    public record Input(String name, Class<?> type, List<String> values, String tie) {
    }

    /** Generated rows, and how many boundary rows did not fit under the limit. */
    public record Cases(List<List<Object>> rows, int dropped) {
    }

    /** Returns true if every parameter has a type this generator can produce values for. */
    public static boolean supports(List<Class<?>> parameterTypes) {
        return unsupported(parameterTypes) == null;
    }

    /** Name of the first parameter type that cannot be generated, or null if all are supported. */
    public static String unsupported(List<Class<?>> parameterTypes) {
        for (Class<?> type : parameterTypes) {
            if (!(type == BigDecimal.class || type == int.class || type == Integer.class || type == long.class
                    || type == Long.class || type == LocalDate.class || type == boolean.class || type == Boolean.class
                    || type == double.class || type == Double.class || type.isEnum())) {
                return type.getSimpleName();
            }
        }
        return null;
    }

    /**
     * Generates up to {@code maxCases} input rows.
     *
     * @param params        declared parameters (names give hints: "rate", "months", ...)
     * @param types         runtime parameter types, same order as {@code params}
     * @param extraDecimals decimal constants found in the method; each is tried as is and one cent either side
     */
    public static List<List<Object>> cases(List<MethodFinding.Param> params, List<Class<?>> types,
                                           List<String> extraDecimals, int maxCases) {
        List<Input> inputs = new ArrayList<>();
        for (int i = 0; i < params.size(); i++) {
            inputs.add(new Input(params.get(i).name(), types.get(i), null, null));
        }
        return cases(inputs, extraDecimals, maxCases).rows();
    }

    /**
     * Generates up to {@code maxCases} input rows. Tied columns (such as the currency of two amounts) get the same
     * value in every row, except for one extra row per tied column where only that one differs.
     */
    public static Cases cases(List<Input> inputs, List<String> extraDecimals, int maxCases) {
        if (inputs.isEmpty()) {
            return new Cases(List.of(List.of()), 0);
        }
        List<List<Object>> candidates = new ArrayList<>();
        List<Object> typical = new ArrayList<>();
        Map<String, List<Integer>> columnsThatMoveTogether = new LinkedHashMap<>();
        for (int i = 0; i < inputs.size(); i++) {
            Input input = inputs.get(i);
            String hint = input.name().substring(input.name().lastIndexOf('.') + 1);
            List<Object> values;
            if (input.values() == null) {
                values = valuesFor(hint, input.type(), extraDecimals);
                typical.add(typicalFor(hint, input.type(), values));
            } else {
                values = input.values().stream().map(v -> parse(v, input.type())).toList();
                typical.add(values.get(0));
            }
            candidates.add(values);
            columnsThatMoveTogether.computeIfAbsent(input.tie() == null ? "#" + i : input.tie(), k -> new ArrayList<>()).add(i);
        }
        List<List<Integer>> groups = List.copyOf(columnsThatMoveTogether.values());

        Map<String, List<Object>> rows = new LinkedHashMap<>();
        addRow(rows, typical);
        for (List<Integer> group : groups) {
            for (Object value : candidates.get(group.get(0))) {
                List<Object> row = new ArrayList<>(typical);
                group.forEach(i -> row.set(i, value));
                addRow(rows, row);
            }
            if (group.size() > 1 && candidates.get(group.get(0)).size() > 1) {
                for (int i : group) {
                    List<Object> row = new ArrayList<>(typical);
                    row.set(i, candidates.get(i).get(1));
                    addRow(rows, row);
                }
            }
        }

        long total = 1;
        for (List<Integer> group : groups) {
            total = Math.multiplyExact(total, candidates.get(group.get(0)).size());
        }
        int remaining = maxCases - rows.size();
        if (remaining > 0 && total > rows.size()) {
            long step = Math.max(1, total / remaining);
            for (long index = step / 2; index < total && rows.size() < maxCases; index += step) {
                addRow(rows, combination(candidates, groups, index));
            }
        }
        List<List<Object>> result = new ArrayList<>(rows.values());
        return result.size() > maxCases ? new Cases(result.subList(0, maxCases), result.size() - maxCases) : new Cases(result, 0);
    }

    private static void addRow(Map<String, List<Object>> rows, List<Object> row) {
        rows.putIfAbsent(row.toString(), List.copyOf(row));
    }

    private static List<Object> combination(List<List<Object>> candidates, List<List<Integer>> groups, long index) {
        Object[] row = new Object[candidates.size()];
        long rest = index;
        for (List<Integer> group : groups) {
            List<Object> values = candidates.get(group.get(0));
            Object value = values.get((int) (rest % values.size()));
            group.forEach(i -> row[i] = value);
            rest /= values.size();
        }
        return List.of(row);
    }

    /** Whether a value of this type can be written in a types file. */
    static boolean canParse(Class<?> type) {
        return type == String.class || unsupported(List.of(type)) == null;
    }

    /** A value written in a types file, as an object of the given type. */
    static Object parse(String text, Class<?> type) {
        try {
            if (type == String.class) {
                return text;
            } else if (type == BigDecimal.class) {
                return new BigDecimal(text);
            } else if (type == int.class || type == Integer.class) {
                return Integer.valueOf(text);
            } else if (type == long.class || type == Long.class) {
                return Long.valueOf(text);
            } else if (type == double.class || type == Double.class) {
                return Double.valueOf(text);
            } else if (type == LocalDate.class) {
                return LocalDate.parse(text);
            } else if ((type == boolean.class || type == Boolean.class) && (text.equals("true") || text.equals("false"))) {
                return Boolean.valueOf(text);
            } else if (type.isEnum()) {
                for (Object constant : type.getEnumConstants()) {
                    if (((Enum<?>) constant).name().equals(text)) {
                        return constant;
                    }
                }
            }
        } catch (NumberFormatException | java.time.format.DateTimeParseException e) {
            // reported below in plain words
        }
        throw new IllegalArgumentException("\"" + text + "\" is not a " + type.getSimpleName());
    }

    static List<Object> valuesFor(String name, Class<?> type, List<String> extraDecimals) {
        if (type == BigDecimal.class) {
            Set<String> values = new LinkedHashSet<>(RATE_NAME.matcher(name).matches() ? RATE_VALUES : MONEY_VALUES);
            if (!RATE_NAME.matcher(name).matches()) {
                for (String literal : extraDecimals) {
                    BigDecimal value = new BigDecimal(literal);
                    BigDecimal cent = new BigDecimal("0.01");
                    values.add(value.subtract(cent).toPlainString());
                    values.add(value.toPlainString());
                    values.add(value.add(cent).toPlainString());
                }
            }
            return values.stream().map(v -> (Object) new BigDecimal(v)).toList();
        }
        if (type == int.class || type == Integer.class) {
            return (TERM_NAME.matcher(name).matches() ? TERM_VALUES : INT_VALUES).stream().map(v -> (Object) v).toList();
        }
        if (type == long.class || type == Long.class) {
            return (TERM_NAME.matcher(name).matches() ? TERM_VALUES : INT_VALUES).stream().map(v -> (Object) v.longValue()).toList();
        }
        if (type == LocalDate.class) {
            return List.copyOf(DATE_VALUES);
        }
        if (type == boolean.class || type == Boolean.class) {
            return List.of(true, false);
        }
        if (type == double.class || type == Double.class) {
            return MONEY_VALUES.stream().map(v -> (Object) Double.parseDouble(v)).toList();
        }
        if (type.isEnum()) {
            return List.of((Object[]) type.getEnumConstants());
        }
        throw new IllegalArgumentException("Unsupported parameter type " + type.getName());
    }

    private static Object typicalFor(String name, Class<?> type, List<Object> values) {
        if (type == BigDecimal.class) {
            return new BigDecimal(RATE_NAME.matcher(name).matches() ? "4.93" : "1000.00");
        }
        if (type == int.class || type == Integer.class) {
            return 12;
        }
        if (type == long.class || type == Long.class) {
            return 12L;
        }
        if (type == LocalDate.class) {
            return LocalDate.of(2025, 6, 30);
        }
        if (type == double.class || type == Double.class) {
            return 1000.0;
        }
        return values.get(0);
    }

    private InputGenerator() {
    }
}
