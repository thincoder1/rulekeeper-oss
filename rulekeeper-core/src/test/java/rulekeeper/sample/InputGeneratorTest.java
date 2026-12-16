package rulekeeper.sample;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import rulekeeper.scan.MethodFinding;

class InputGeneratorTest {

    private static final List<MethodFinding.Param> PARAMS = List.of(
            new MethodFinding.Param("BigDecimal", "balance"),
            new MethodFinding.Param("BigDecimal", "annualRatePercent"),
            new MethodFinding.Param("LocalDate", "day"));
    private static final List<Class<?>> TYPES = List.of(BigDecimal.class, BigDecimal.class, LocalDate.class);

    @Test
    void moneyValuesIncludeHalfCentTiesAndLeapDay() {
        List<Object> money = InputGenerator.valuesFor("balance", BigDecimal.class, List.of());
        assertTrue(money.contains(new BigDecimal("10.005")));
        assertTrue(money.contains(new BigDecimal("2501.00")));
        assertTrue(InputGenerator.valuesFor("day", LocalDate.class, List.of()).contains(LocalDate.of(2024, 2, 29)));
    }

    @Test
    void literalsAddOneCentEitherSide() {
        List<Object> values = InputGenerator.valuesFor("amount", BigDecimal.class, List.of("50.00"));
        assertTrue(values.contains(new BigDecimal("49.99")));
        assertTrue(values.contains(new BigDecimal("50.00")));
        assertTrue(values.contains(new BigDecimal("50.01")));
    }

    @Test
    void rateParametersGetRateValues() {
        List<Object> rates = InputGenerator.valuesFor("annualRatePercent", BigDecimal.class, List.of("50.00"));
        assertTrue(rates.contains(new BigDecimal("4.93")));
        assertTrue(!rates.contains(new BigDecimal("50.00")));
    }

    @Test
    void everyValueOfEveryParameterAppearsAtLeastOnce() {
        List<List<Object>> cases = InputGenerator.cases(PARAMS, TYPES, List.of(), 60);
        for (int i = 0; i < PARAMS.size(); i++) {
            for (Object value : InputGenerator.valuesFor(PARAMS.get(i).name(), TYPES.get(i), List.of())) {
                final int column = i;
                assertTrue(cases.stream().anyMatch(row -> row.get(column).equals(value)), "missing " + value);
            }
        }
    }

    @Test
    void respectsCapAndIsDeterministic() {
        List<List<Object>> first = InputGenerator.cases(PARAMS, TYPES, List.of(), 40);
        List<List<Object>> second = InputGenerator.cases(PARAMS, TYPES, List.of(), 40);
        assertTrue(first.size() <= 40);
        assertEquals(first, second);
    }

    @Test
    void reportsUnsupportedTypes() {
        assertEquals("String", InputGenerator.unsupported(List.of(BigDecimal.class, String.class)));
        assertTrue(InputGenerator.supports(List.of(BigDecimal.class, int.class, LocalDate.class)));
    }
}
