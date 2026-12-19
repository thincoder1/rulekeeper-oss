package rulekeeper.ai.claude;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.batches.BatchCreateParams;
import com.anthropic.models.messages.batches.MessageBatch;
import com.anthropic.models.messages.batches.MessageBatchIndividualResponse;

import rulekeeper.propose.Proposal;
import rulekeeper.propose.ProposalRequest;
import rulekeeper.propose.ProposalSpec;
import rulekeeper.propose.RuleProposer;

/**
 * Proposes rules with Claude through the customer's own Anthropic account.
 *
 * <p>Credentials come from the environment the way every Anthropic SDK reads them
 * ({@code ANTHROPIC_API_KEY}, or a profile from {@code ant auth login}); {@code ANTHROPIC_BASE_URL}
 * points it at a company gateway. Only what {@link ProposalRequest#prompt()} shows is sent.
 *
 * <p>Two modes:
 * <ul>
 *   <li>{@code batch} (default): one Message Batch at half the price. The batch id is saved, so running
 *       the command again after an interruption collects the same batch instead of paying twice.</li>
 *   <li>{@code sync}: one request per method, with server-side refusal fallbacks enabled.</li>
 * </ul>
 */
public final class ClaudeRuleProposer implements RuleProposer {

    /** Registered through {@code META-INF/services}; selected with {@code --proposer claude}. */
    public static final class Factory implements RuleProposer.Factory {

        @Override
        public String name() {
            return "claude";
        }

        @Override
        public RuleProposer create(Map<String, String> options) {
            String mode = options.getOrDefault("--mode", "batch");
            if (!mode.equals("batch") && !mode.equals("sync")) {
                throw new IllegalArgumentException("--mode must be batch or sync");
            }
            return new ClaudeRuleProposer(AnthropicOkHttpClient.fromEnv(), options.getOrDefault("--model", DEFAULT_MODEL),
                    mode, options.getOrDefault("--effort", "high"),
                    Long.parseLong(options.getOrDefault("--poll-seconds", "30")));
        }
    }

    static final String DEFAULT_MODEL = "claude-opus-5-5";
    private static final long MAX_TOKENS = 16000L;
    private static final String STATE_FILE = "claude-batch.tsv";

    private final AnthropicClient client;
    private final String model;
    private final String mode;
    private final String effort;
    private final long pollSeconds;

    ClaudeRuleProposer(AnthropicClient client, String model, String mode, String effort, long pollSeconds) {
        this.client = client;
        this.model = model;
        this.mode = mode;
        this.effort = effort;
        this.pollSeconds = pollSeconds;
    }

    @Override
    public String describe() {
        return "Claude API (" + mode + ", requested model " + model + ")";
    }

    @Override
    public Map<String, Proposal> propose(List<ProposalRequest> requests, Path stateDir) throws Exception {
        return mode.equals("sync") ? proposeOneByOne(requests) : proposeInBatch(requests, stateDir);
    }

    private Map<String, Proposal> proposeOneByOne(List<ProposalRequest> requests) {
        Map<String, Proposal> answers = new LinkedHashMap<>();
        for (ProposalRequest request : requests) {
            System.out.println("  asking about " + request.ruleId());
            BetaMessage message = client.beta().messages().create(
                    com.anthropic.models.beta.messages.MessageCreateParams.builder()
                            .model(model)
                            .maxTokens(MAX_TOKENS)
                            .system(ProposalSpec.SYSTEM_PROMPT)
                            .addUserMessage(request.prompt())
                            .outputConfig(BetaOutputConfig.builder()
                                    .effort(BetaOutputConfig.Effort.of(effort))
                                    .format(BetaJsonOutputFormat.builder().schema(betaSchema()).build())
                                    .build())
                            .fallbacksDefault()
                            .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                            .build());
            String stop = message.stopReason().map(Object::toString).orElse("");
            StringBuilder text = new StringBuilder();
            message.content().forEach(block -> block.text().ifPresent(t -> text.append(t.text())));
            answers.put(request.ruleId(), answer(stop, text.toString(), message.model().toString()));
        }
        return answers;
    }

    private Map<String, Proposal> proposeInBatch(List<ProposalRequest> requests, Path stateDir) throws Exception {
        Path state = stateDir.resolve(STATE_FILE);
        Map<String, String> customIdToRule = new LinkedHashMap<>();
        String batchId;
        if (Files.exists(state)) {
            List<String> lines = Files.readAllLines(state, StandardCharsets.UTF_8);
            batchId = lines.get(0).strip();
            for (String line : lines.subList(1, lines.size())) {
                String[] parts = line.split("\t", 2);
                customIdToRule.put(parts[0], parts[1]);
            }
            System.out.println("  resuming batch " + batchId + " from an earlier run (no new charge)");
        } else {
            BatchCreateParams.Builder batch = BatchCreateParams.builder();
            for (int i = 0; i < requests.size(); i++) {
                String customId = "rule-" + i;
                customIdToRule.put(customId, requests.get(i).ruleId());
                batch.addRequest(BatchCreateParams.Request.builder()
                        .customId(customId)
                        .params(BatchCreateParams.Request.Params.builder()
                                .model(model)
                                .maxTokens(MAX_TOKENS)
                                .system(ProposalSpec.SYSTEM_PROMPT)
                                .addUserMessage(requests.get(i).prompt())
                                .outputConfig(OutputConfig.builder()
                                        .effort(OutputConfig.Effort.of(effort))
                                        .format(JsonOutputFormat.builder().schema(schema()).build())
                                        .build())
                                .build())
                        .build());
            }
            MessageBatch created = client.messages().batches().create(batch.build());
            batchId = created.id();
            saveState(state, batchId, customIdToRule);
            System.out.println("  submitted batch " + batchId + " with " + requests.size()
                    + " methods; most batches finish within an hour");
        }

        MessageBatch batch = client.messages().batches().retrieve(batchId);
        while (!batch.processingStatus().equals(MessageBatch.ProcessingStatus.ENDED)) {
            System.out.println("  batch " + batchId + " still processing; checking again in " + pollSeconds + " s"
                    + " (safe to stop; run the same command later to collect it)");
            Thread.sleep(pollSeconds * 1000);
            batch = client.messages().batches().retrieve(batchId);
        }

        Map<String, Proposal> answers = new LinkedHashMap<>();
        try (StreamResponse<MessageBatchIndividualResponse> results =
                     client.messages().batches().resultsStreaming(batchId)) {
            results.stream().forEach(response -> {
                String ruleId = customIdToRule.get(response.customId());
                if (ruleId == null) {
                    return;
                }
                response.result().succeeded().ifPresent(ok -> {
                    Message message = ok.message();
                    String stop = message.stopReason().map(Object::toString).orElse("");
                    StringBuilder text = new StringBuilder();
                    message.content().forEach(block -> block.text().ifPresent(t -> text.append(t.text())));
                    answers.put(ruleId, answer(stop, text.toString(), message.model().toString()));
                });
                response.result().errored().ifPresent(failed ->
                        answers.put(ruleId, Proposal.declined("request failed: " + failed.error().error())));
                response.result().canceled().ifPresent(c -> answers.put(ruleId, Proposal.declined("request canceled")));
                response.result().expired().ifPresent(e -> answers.put(ruleId, Proposal.declined("request expired")));
            });
        }
        Files.deleteIfExists(state);
        return answers;
    }

    /** Interprets one answer: refusals and truncated answers become declined proposals. */
    static Proposal answer(String stopReason, String text, String answeringModel) {
        if (stopReason.equals("refusal")) {
            return Proposal.declined("the model declined to answer (refusal)");
        }
        if (stopReason.equals("max_tokens")) {
            return Proposal.declined("the answer was cut off at the token limit");
        }
        return ProposalFormat.parse(text, answeringModel);
    }

    private static void saveState(Path state, String batchId, Map<String, String> customIdToRule) throws IOException {
        Files.createDirectories(state.getParent());
        List<String> lines = new ArrayList<>();
        lines.add(batchId);
        customIdToRule.forEach((customId, ruleId) -> lines.add(customId + "\t" + ruleId));
        Files.write(state, lines, StandardCharsets.UTF_8);
    }

    private static JsonOutputFormat.Schema schema() {
        JsonOutputFormat.Schema.Builder b = JsonOutputFormat.Schema.builder();
        ProposalSpec.schema().forEach((k, v) -> b.putAdditionalProperty(k, JsonValue.from(v)));
        return b.build();
    }

    private static BetaJsonOutputFormat.Schema betaSchema() {
        BetaJsonOutputFormat.Schema.Builder b = BetaJsonOutputFormat.Schema.builder();
        ProposalSpec.schema().forEach((k, v) -> b.putAdditionalProperty(k, JsonValue.from(v)));
        return b.build();
    }
}
