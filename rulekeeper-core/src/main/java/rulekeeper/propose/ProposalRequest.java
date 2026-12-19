package rulekeeper.propose;

import java.util.List;

/**
 * Everything a proposer is given about one method, and nothing more: the method's own source, the
 * field declarations of its class, the same-class methods it calls, its parameters, and some of the
 * examples recorded by running it.
 *
 * @param ruleId      method id, for example {@code minibank.money.FeeCalculator.wireTransferFee(BigDecimal)}
 * @param sourceFile  path relative to the source root, for example {@code minibank/money/FeeCalculator.java}
 * @param method      the method's source lines, each as {@code "31| code"}
 * @param fields      the class's field declarations, same format
 * @param helpers     the same-class methods it calls, same format; empty if none
 * @param parameters  parameter names, in order
 * @param signals     why the scanner counted this as money logic
 * @param examples    recorded examples, each as {@code "amount=1000.00 -> 5.00"}
 */
public record ProposalRequest(String ruleId, String sourceFile, String method, String fields, String helpers,
                              List<String> parameters, List<String> signals, List<String> examples) {

    public ProposalRequest {
        parameters = List.copyOf(parameters);
        signals = List.copyOf(signals);
        examples = List.copyOf(examples);
    }

    /** The text sent to the model for this method. Deterministic, so runs can be compared. */
    public String prompt() {
        StringBuilder p = new StringBuilder();
        p.append("Method: ").append(ruleId).append('\n');
        p.append("File: ").append(sourceFile).append('\n');
        p.append("Parameters: ").append(String.join(", ", parameters)).append('\n');
        p.append("Money signals found by the scanner: ").append(String.join(", ", signals)).append("\n\n");
        p.append("<class_fields>\n").append(fields.isEmpty() ? "(none)\n" : fields).append("</class_fields>\n\n");
        p.append("<method_source>\n").append(method).append("</method_source>\n\n");
        if (!helpers.isEmpty()) {
            p.append("<helper_methods>\n");
            p.append("Methods of the same class that the method above calls. Describe the rule the method applies "
                    + "through them; cite their lines where the sentence relies on them.\n");
            p.append(helpers).append("</helper_methods>\n\n");
        }
        p.append("<recorded_examples>\n");
        p.append("These were produced by running the code on boundary inputs. They show what the code does today.\n");
        examples.forEach(e -> p.append(e).append('\n'));
        p.append("</recorded_examples>\n");
        return p.toString();
    }
}
