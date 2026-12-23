package rulekeeper.sample;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Looks inside objects: did a call change its inputs, and would a result print as a memory address? */
final class ObjectState {

    private static final int MAX_DEPTH = 8;

    /** Every field value reachable from the object, as text. Two equal texts mean nothing visible changed. */
    static String of(Object value) {
        StringBuilder out = new StringBuilder();
        describe(value, out, new IdentityHashMap<>(), 0);
        return out.toString();
    }

    private static void describe(Object value, StringBuilder out, Map<Object, Integer> seen, int depth) {
        if (value == null) {
            out.append("null");
            return;
        }
        Class<?> type = value.getClass();
        if (value instanceof Enum<?> constant) {
            out.append(constant.name());
        } else if (value instanceof Class<?> c) {
            out.append(c.getName());
        } else if (seen.putIfAbsent(value, seen.size()) != null) {
            out.append('^').append(seen.get(value));
        } else if (depth > MAX_DEPTH) {
            out.append("...");
        } else if (type.isArray()) {
            out.append('[');
            for (int i = 0; i < Array.getLength(value); i++) {
                describe(Array.get(value, i), out, seen, depth + 1);
                out.append(',');
            }
            out.append(']');
        } else if (value instanceof Map<?, ?> map && isJdk(type)) {
            out.append('{');
            map.forEach((k, v) -> {
                describe(k, out, seen, depth + 1);
                out.append('=');
                describe(v, out, seen, depth + 1);
                out.append(',');
            });
            out.append('}');
        } else if (value instanceof Collection<?> items && isJdk(type)) {
            out.append('(');
            items.forEach(item -> {
                describe(item, out, seen, depth + 1);
                out.append(',');
            });
            out.append(')');
        } else if (isJdk(type)) {
            out.append(type.getSimpleName()).append(':').append(value);
        } else {
            out.append(type.getName()).append('{');
            for (Field f : fields(type)) {
                out.append(f.getName()).append('=');
                try {
                    f.setAccessible(true);
                    describe(f.get(value), out, seen, depth + 1);
                } catch (IllegalAccessException | RuntimeException e) {
                    out.append('?');
                }
                out.append(',');
            }
            out.append('}');
        }
    }

    private static List<Field> fields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Class<?> c = type; c != null && !isJdk(c); c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && !f.isSynthetic()) {
                    fields.add(f);
                }
            }
        }
        return fields;
    }

    private static boolean isJdk(Class<?> type) {
        return type.getClassLoader() == null || type.getClassLoader() == ClassLoader.getPlatformClassLoader();
    }

    /**
     * Whether printing the value would show a memory address such as {@code Loan@1a2b3c}, which differs on every run.
     * Looks inside collections, maps and optionals.
     */
    static boolean printsAsAddress(Object value) {
        return printsAsAddress(value, 0);
    }

    private static boolean printsAsAddress(Object value, int depth) {
        if (value == null || depth > MAX_DEPTH) {
            return false;
        }
        Class<?> type = value.getClass();
        if (type.isArray()) {
            return true;
        }
        if (value instanceof Collection<?> items && isJdk(type)) {
            return items.stream().anyMatch(i -> printsAsAddress(i, depth + 1));
        }
        if (value instanceof Map<?, ?> map && isJdk(type)) {
            return map.entrySet().stream().anyMatch(e -> printsAsAddress(e.getKey(), depth + 1) || printsAsAddress(e.getValue(), depth + 1));
        }
        if (value instanceof Optional<?> o) {
            return o.isPresent() && printsAsAddress(o.get(), depth + 1);
        }
        try {
            return type.getMethod("toString").getDeclaringClass() == Object.class;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    private ObjectState() {
    }
}
