package rulekeeper.ai.gemini;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.google.genai.errors.ApiException;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;

import rulekeeper.propose.Proposal;
import rulekeeper.propose.ProposalRequest;
import rulekeeper.propose.ProposalSpec;
import rulekeeper.propose.RuleProposer;

/**
 * Proposes rules with Gemini through the Gemini API (a Google AI Studio key).
 *
 * <p>The key is read from {@code GOOGLE_API_KEY} (or the older {@code GEMINI_API_KEY}) by Google's SDK;
 * RuleKeeper never reads, stores or prints it. One request per method; a method that fails (for example
 * at a free-tier rate limit) is simply asked again the next time the command runs.
 *
 * <p>Data use: on Google's free tier, what is sent may be used to improve Google's products and may be
 * read by human reviewers. Use the free tier only for code you are allowed to share, such as the demo
 * bank; use a paid tier or an on-premises model for customer code.
 */
public final class GeminiRuleProposer implements RuleProposer {

    /** Registered through {@code META-INF/services}; selected with {@code --proposer gemini}. */
    public static final class Factory implements RuleProposer.Factory {

        @Override
        public String name() {
            return "gemini";
        }

        @Override
        public RuleProposer create(Map<String, String> options) {
            if (isBlank(System.getenv("GOOGLE_API_KEY")) && isBlank(System.getenv("GEMINI_API_KEY"))) {
                throw new IllegalArgumentException("No Gemini API key: set GOOGLE_API_KEY in your shell "
                        + "(create a key at https://aistudio.google.com/apikey)");
            }
            return new GeminiRuleProposer(new Client(), options.getOrDefault("--model", DEFAULT_MODEL),
                    Long.parseLong(options.getOrDefault("--pause-seconds", "5")));
        }

        private static boolean isBlank(String s) {
            return s == null || s.isBlank();
        }
    }

    /** Stable and free of charge on the Gemini API free tier as of December 2026. */
    static final String DEFAULT_MODEL = "gemini-3.8-flash";
    private static final int MAX_OUTPUT_TOKENS = 16000;

    private final Client client;
    private final String model;
    private final long pauseSeconds;

    GeminiRuleProposer(Client client, String model, long pauseSeconds) {
        this.client = client;
        this.model = model;
        this.pauseSeconds = pauseSeconds;
    }

    @Override
    public String describe() {
        return "Gemini API (requested model " + model + ")";
    }

    @Override
    public Map<String, Proposal> propose(List<ProposalRequest> requests, Path stateDir) throws Exception {
        System.out.println("  Note: on Google's free tier, what is sent may be used to improve Google's products"
                + " and read by human reviewers. Fine for the demo bank; use a paid tier for customer code.");
        GenerateContentConfig config = GenerateContentConfig.builder()
                .systemInstruction(Content.fromParts(Part.fromText(ProposalSpec.SYSTEM_PROMPT)))
                .responseMimeType("application/json")
                .responseJsonSchema(ProposalSpec.schema())
                .maxOutputTokens(MAX_OUTPUT_TOKENS)
                .build();
        Map<String, Proposal> answers = new LinkedHashMap<>();
        for (int i = 0; i < requests.size(); i++) {
            ProposalRequest request = requests.get(i);
            if (i > 0 && pauseSeconds > 0) {
                Thread.sleep(pauseSeconds * 1000);
            }
            System.out.println("  asking about " + request.ruleId());
            try {
                GenerateContentResponse response = client.models.generateContent(model, request.prompt(), config);
                String block = response.promptFeedback().flatMap(f -> f.blockReason()).map(Object::toString).orElse("");
                String finish = response.candidates().filter(c -> !c.isEmpty())
                        .flatMap(c -> c.get(0).finishReason()).map(Object::toString).orElse("");
                String text = block.isEmpty() && !finish.isEmpty() ? response.text() : "";
                answers.put(request.ruleId(), answer(block, finish, text, response.modelVersion().orElse(model)));
            } catch (ApiException e) {
                answers.put(request.ruleId(), Proposal.declined(e.code() == 429
                        ? "rate limit reached (HTTP 429); run the same command later to continue"
                        : "request failed: HTTP " + e.code() + " " + e.status()));
            }
        }
        return answers;
    }

    /** Interprets one answer: blocked prompts, safety stops and truncated answers become declined proposals. */
    static Proposal answer(String blockReason, String finishReason, String text, String answeringModel) {
        if (!blockReason.isEmpty()) {
            return Proposal.declined("Gemini blocked the request (" + blockReason + ")");
        }
        if (finishReason.equals("MAX_TOKENS")) {
            return Proposal.declined("the answer was cut off at the token limit");
        }
        if (!finishReason.equals("STOP")) {
            return Proposal.declined("Gemini stopped without an answer (" + (finishReason.isEmpty() ? "no reason given" : finishReason) + ")");
        }
        Object parsed;
        try {
            parsed = new ObjectMapper().readValue(text, Object.class);
        } catch (Exception e) {
            return Proposal.declined("the answer was not valid JSON");
        }
        return ProposalSpec.fromAnswer(parsed, answeringModel);
    }
}
