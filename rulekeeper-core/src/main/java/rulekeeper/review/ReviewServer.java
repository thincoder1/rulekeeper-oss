package rulekeeper.review;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import rulekeeper.rules.Rule;
import rulekeeper.rules.RuleFile;
import rulekeeper.rules.RuleValidator;
import rulekeeper.scan.MethodFinding;
import rulekeeper.scan.MethodSource;
import rulekeeper.scan.MoneyScanner;
import rulekeeper.types.TypesFile;

/**
 * The review screen: a local web page where a person answers keep / bug / don't know for each rule.
 *
 * <p>Uses only the JDK's built-in HTTP server and listens on 127.0.0.1 only. Every change is written to
 * the rule's YAML file, so decisions are reviewed and kept in version control like any other change.
 * Requests from other web pages are refused: each form carries a random token made at start-up, and the
 * Host header must name this machine. The reviewer's name is what they started the screen with; it is
 * self-declared (the commit and the pull request review are the stronger record until signed evidence).
 */
public final class ReviewServer {

    private final Path src;
    private final TypesFile types;
    private final Path rulesDir;
    private final String reviewer;
    private final String today;
    private final String token = newToken();
    private HttpServer server;
    private int port;

    public ReviewServer(Path src, Path rulesDir, String reviewer, String today) {
        this(src, rulesDir, reviewer, today, TypesFile.NONE);
    }

    public ReviewServer(Path src, Path rulesDir, String reviewer, String today, TypesFile types) {
        this.types = types;
        this.src = src;
        this.rulesDir = rulesDir;
        this.reviewer = reviewer.strip();
        this.today = today;
    }

    /** Starts listening on 127.0.0.1; {@code port} 0 picks a free port. Returns the page's address. */
    public String start(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.createContext("/", this::handle);
        server.start();
        this.port = server.getAddress().getPort();
        return "http://127.0.0.1:" + this.port + "/";
    }

    public void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private void handle(HttpExchange ex) throws IOException {
        try {
            String host = ex.getRequestHeaders().getFirst("Host");
            if (host == null || !(host.equals("127.0.0.1:" + port) || host.equals("localhost:" + port))) {
                send(ex, 403, page("Refused", "<p>This review screen only answers requests addressed to this machine.</p>"));
                return;
            }
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            if (method.equals("GET") && path.equals("/")) {
                send(ex, 200, index());
            } else if (method.equals("GET") && path.equals("/rule")) {
                String file = query(ex).getOrDefault("file", "");
                send(ex, 200, rulePage(file, null));
            } else if (method.equals("POST") && path.equals("/decide")) {
                decide(ex);
            } else {
                send(ex, 404, page("Not found", "<p><a href=\"/\">Back to all rules</a></p>"));
            }
        } catch (Exception e) {
            send(ex, 500, page("Error", "<p>" + html(String.valueOf(e.getMessage())) + "</p><p><a href=\"/\">Back to all rules</a></p>"));
        } finally {
            ex.close();
        }
    }

    // ---------------------------------------------------------------- pages

    private String index() throws IOException {
        Map<String, Rule> rules = rules();
        Map<String, MethodFinding> findings = findings();
        StringBuilder waiting = new StringBuilder();
        StringBuilder claims = new StringBuilder();
        StringBuilder unknown = new StringBuilder();
        StringBuilder decided = new StringBuilder();
        for (Map.Entry<String, Rule> e : rules.entrySet()) {
            Rule r = e.getValue();
            String row = "<tr><td><a href=\"/rule?file=" + url(e.getKey()) + "\"><code>" + html(shortId(r.id())) + "</code></a></td><td>"
                    + html(r.sentence().isBlank() ? "(no sentence yet)" : r.sentence())
                    + (r.proposal().isEmpty() || r.status() != Rule.Status.DRAFT ? "" : " <span class=\"ai\">AI guess</span>")
                    + "</td><td>" + html(Review.describe(r)) + "</td></tr>\n";
            if (r.status() == Rule.Status.DRAFT) {
                waiting.append(row);
            } else if (r.awaitingSecondApprover()) {
                claims.append(row);
            } else if (r.status() == Rule.Status.UNKNOWN) {
                unknown.append(row);
            } else {
                decided.append(row);
            }
        }
        StringBuilder noRule = new StringBuilder();
        for (MethodFinding f : findings.values()) {
            if (!rules.values().stream().map(Rule::id).toList().contains(f.id())) {
                String why = f.reasons().isEmpty() ? f.category().name().toLowerCase().replace('_', ' ') : String.join("; ", f.reasons());
                noRule.append("<li><code>").append(html(f.id())).append("</code>: ").append(html(why)).append("</li>\n");
            }
        }
        StringBuilder body = new StringBuilder();
        body.append("<p class=\"who\">Reviewing as <b>").append(html(reviewer)).append("</b>. Rules folder: <code>")
                .append(html(rulesDir.toString())).append("</code></p>\n");
        body.append("<p>For each rule, look at the recorded examples and answer: <b>keep</b> (they are correct), "
                + "<b>bug</b> (they show wrong behavior; a second person must confirm), or <b>don't know</b> "
                + "(current behavior stays locked). Your answers are written to the rule files.</p>\n");
        body.append(section("Waiting for a decision", waiting, "Nothing is waiting."));
        body.append(section("Bug claims waiting for a second person", claims, "No bug claims are waiting."));
        body.append(section("Not known yet (behavior locked)", unknown, "None."));
        body.append(section("Decided", decided, "Nothing decided yet."));
        body.append("<h2>Money methods with no rule</h2>\n");
        body.append(noRule.isEmpty() ? "<p>None.</p>\n" : "<p>These are not checked. Each is listed with the reason it was not run.</p><ul>\n" + noRule + "</ul>\n");
        body.append("<p class=\"next\">After deciding, regenerate the checks: <code>rulekeeper checks --src &lt;dir&gt; --rules &lt;dir&gt; --out &lt;test dir&gt;</code>, then commit the rule files and checks together.</p>\n");
        return page("RuleKeeper review", body.toString());
    }

    private String rulePage(String file, String error) throws IOException {
        Map<String, Rule> rules = rules();
        Rule r = rules.get(file);
        if (r == null) {
            return page("Rule not found", "<p>No rule file named <code>" + html(file) + "</code>.</p><p><a href=\"/\">Back</a></p>");
        }
        MethodFinding finding = findings().get(r.id());
        StringBuilder b = new StringBuilder();
        b.append("<p><a href=\"/\">&larr; All rules</a></p>\n");
        if (error != null) {
            b.append("<p class=\"error\">").append(html(error)).append("</p>\n");
        }
        b.append("<p>Source: <code>").append(html(r.source())).append("</code> &middot; Status: <b>")
                .append(html(Review.describe(r))).append("</b>");
        if (!r.decision().by().isBlank()) {
            b.append(" &middot; on ").append(html(r.decision().at()));
            if (!r.decision().reason().isBlank()) {
                b.append(" &middot; reason: ").append(html(r.decision().reason()));
            }
        }
        b.append("</p>\n");
        b.append("<h2>Rule</h2>\n<p class=\"sentence\">").append(html(r.sentence().isBlank() ? "(no sentence yet)" : r.sentence())).append("</p>\n");
        if (!r.proposal().isEmpty()) {
            b.append("<div class=\"ai-box\"><b>AI guess, not a decision.</b> Proposed by ").append(html(r.proposal().by()))
                    .append(" on ").append(html(r.proposal().at())).append(". Check it against the examples below.");
            if (!r.proposal().sources().isEmpty()) {
                b.append("<br>Cited lines (each checked to exist):<ul>");
                r.proposal().sources().forEach(s -> b.append("<li><code>").append(html(s)).append("</code></li>"));
                b.append("</ul>");
            }
            if (!r.proposal().rejected().isEmpty()) {
                b.append("Proposed properties dropped because the examples contradict them:<ul>");
                r.proposal().rejected().forEach(s -> b.append("<li>").append(html(s)).append("</li>"));
                b.append("</ul>");
            }
            b.append("</div>\n");
        }
        b.append(properties(r.properties()));
        b.append(form(file, r));
        b.append("<h2>Recorded examples (").append(r.examples().size()).append(")</h2>\n");
        b.append("<p>Produced by running the code on boundary inputs. They show what the code does today, not what it should do.</p>\n");
        b.append(examples(r));
        if (finding != null) {
            MethodSource source = MethodSource.of(src, finding);
            b.append("<h2>Code</h2>\n<pre>").append(html(source.method())).append("</pre>\n");
            if (!source.helpers().isEmpty()) {
                b.append("<h3>Methods of the same class it calls</h3>\n<pre>").append(html(source.helpers())).append("</pre>\n");
            }
            if (!source.fields().isEmpty()) {
                b.append("<h3>Class fields</h3>\n<pre>").append(html(source.fields())).append("</pre>\n");
            }
        } else {
            b.append("<p class=\"error\">The method was not found in the source. It may have been renamed or removed.</p>\n");
        }
        return page(shortId(r.id()), b.toString());
    }

    private String form(String file, Rule r) {
        List<Review.Answer> allowed = Review.allowed(r, reviewer);
        StringBuilder f = new StringBuilder("<h2>Your answer</h2>\n");
        if (allowed.isEmpty()) {
            if (r.awaitingSecondApprover()) {
                f.append("<p>You claimed this bug. A second, different person must confirm or reject it.</p>\n");
            } else {
                f.append("<p>This rule is decided. To change it, edit its rule file; the change history keeps the record.</p>\n");
            }
            return f.toString();
        }
        f.append("<form method=\"post\" action=\"/decide\">\n");
        f.append("<input type=\"hidden\" name=\"token\" value=\"").append(token).append("\">\n");
        f.append("<input type=\"hidden\" name=\"file\" value=\"").append(html(file)).append("\">\n");
        f.append("<input type=\"hidden\" name=\"version\" value=\"").append(version(r)).append("\">\n");
        if (allowed.contains(Review.Answer.KEEP)) {
            f.append("<label>Rule in plain words (you may correct it)<br><textarea name=\"sentence\" rows=\"3\">")
                    .append(html(r.sentence())).append("</textarea></label>\n");
        } else {
            f.append("<p>").append(html(r.decision().by())).append(" says the recorded behavior is wrong: <i>")
                    .append(html(r.decision().reason())).append("</i></p>\n");
        }
        f.append("<label>Reason (required for bug and not-a-bug)<br><input type=\"text\" name=\"reason\" size=\"80\"></label>\n<p>");
        for (Review.Answer a : allowed) {
            f.append("<button type=\"submit\" name=\"answer\" value=\"").append(a.form()).append("\">")
                    .append(switch (a) {
                        case KEEP -> "Keep: examples are correct";
                        case DONT_KNOW -> "Don't know: keep locked";
                        case BUG -> "Bug: examples are wrong";
                        case CONFIRM_BUG -> "Confirm bug";
                        case NOT_A_BUG -> "Not a bug: keep locked";
                    }).append("</button> ");
        }
        f.append("</p>\n</form>\n");
        return f.toString();
    }

    private void decide(HttpExchange ex) throws IOException {
        Map<String, String> form = parse(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        if (!MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), form.getOrDefault("token", "").getBytes(StandardCharsets.UTF_8))) {
            send(ex, 403, page("Refused", "<p>This form did not come from this review screen. Reload the page and try again.</p>"));
            return;
        }
        String file = form.getOrDefault("file", "");
        Map<String, Rule> rules = rules();
        Rule current = rules.get(file);
        if (current == null) {
            send(ex, 404, page("Rule not found", "<p><a href=\"/\">Back</a></p>"));
            return;
        }
        if (!version(current).equals(form.getOrDefault("version", ""))) {
            send(ex, 409, rulePage(file, "This rule changed since you opened it. Look at it again before answering."));
            return;
        }
        Rule decided;
        try {
            decided = Review.decide(current, Review.Answer.parse(form.getOrDefault("answer", "")), reviewer, today,
                    form.get("reason"), form.get("sentence"));
        } catch (IllegalArgumentException e) {
            send(ex, 400, rulePage(file, e.getMessage()));
            return;
        }
        List<String> problems = RuleValidator.validate(decided, findings().get(decided.id()), types);
        if (!problems.isEmpty()) {
            send(ex, 400, rulePage(file, "Not saved: " + String.join("; ", problems)));
            return;
        }
        RuleFile.write(rulesDir.resolve(file), decided);
        ex.getResponseHeaders().add("Location", "/");
        ex.sendResponseHeaders(303, -1);
    }

    // ---------------------------------------------------------------- helpers

    /** Rule files by file name. The file name in a request must be one of these, so no other path can be reached. */
    private Map<String, Rule> rules() throws IOException {
        Map<String, Rule> out = new TreeMap<>();
        for (Map.Entry<Path, Rule> e : RuleFile.readAll(rulesDir).entrySet()) {
            out.put(e.getKey().getFileName().toString(), e.getValue());
        }
        return out;
    }

    private Map<String, MethodFinding> findings() throws IOException {
        Map<String, MethodFinding> out = new TreeMap<>();
        for (MethodFinding f : new MoneyScanner().scan(src)) {
            out.put(f.id(), f);
        }
        return out;
    }

    private static String newToken() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /** A fingerprint of the rule as shown, so an answer to an outdated page is refused. */
    private static String version(Rule r) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(RuleFile.format(r).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d, 0, 8);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String properties(Rule.Properties p) {
        List<String> items = new ArrayList<>();
        if (!p.rounding().isBlank()) {
            items.add("rounding " + p.rounding());
        }
        if (p.scale() != null) {
            items.add("exactly " + p.scale() + " decimal places");
        }
        if (!p.minimum().isBlank()) {
            items.add("never below " + p.minimum());
        }
        if (!p.maximum().isBlank()) {
            items.add("never above " + p.maximum());
        }
        if (p.neverNegative()) {
            items.add("never negative");
        }
        if (!p.neverDecreasesIn().isBlank()) {
            items.add("never goes down when " + p.neverDecreasesIn() + " goes up");
        }
        if (items.isEmpty()) {
            return "";
        }
        StringBuilder s = new StringBuilder("<p>Properties (each holds for every example): ");
        s.append(html(String.join("; ", items))).append("</p>\n");
        return s.toString();
    }

    private static String examples(Rule r) {
        if (r.examples().isEmpty()) {
            return "<p>No examples recorded.</p>\n";
        }
        StringBuilder t = new StringBuilder("<table class=\"ex\"><tr>");
        r.examples().get(0).inputs().keySet().forEach(k -> t.append("<th>").append(html(k)).append("</th>"));
        boolean amounts = r.examples().stream().anyMatch(e -> !e.amount().isEmpty());
        t.append(amounts ? "<th>result</th><th>amount of result</th></tr>\n" : "<th>result</th></tr>\n");
        for (Rule.Example e : r.examples()) {
            t.append("<tr>");
            e.inputs().values().forEach(v -> t.append("<td>").append(html(v)).append("</td>"));
            t.append("<td class=\"result\">").append(html(e.result()))
                    .append(amounts ? "</td><td>" + html(e.amount()) + "</td></tr>\n" : "</td></tr>\n");
        }
        return t.append("</table>\n").toString();
    }

    private static String section(String title, StringBuilder rows, String empty) {
        if (rows.isEmpty()) {
            return "<h2>" + html(title) + "</h2>\n<p>" + html(empty) + "</p>\n";
        }
        return "<h2>" + html(title) + "</h2>\n<table><tr><th>Method</th><th>Rule</th><th>Status</th></tr>\n" + rows + "</table>\n";
    }

    private static String shortId(String id) {
        int paren = id.indexOf('(');
        String head = paren < 0 ? id : id.substring(0, paren);
        int dot = head.lastIndexOf('.', head.lastIndexOf('.') - 1);
        return id.substring(dot + 1);
    }

    private static String page(String title, String body) {
        return "<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\"><title>" + html(title) + "</title>\n<style>\n"
                + "body{font:15px/1.5 system-ui,sans-serif;max-width:1100px;margin:2em auto;padding:0 1em;color:#1d2430}\n"
                + "h1{font-size:1.5em}h2{font-size:1.15em;margin-top:1.8em;border-bottom:1px solid #d8dde6}\n"
                + "table{border-collapse:collapse;width:100%}td,th{border:1px solid #d8dde6;padding:.3em .5em;text-align:left;vertical-align:top}\n"
                + "th{background:#f3f5f8}pre{background:#f6f8fa;padding:.8em;overflow-x:auto;font-size:13px}\n"
                + ".ai{background:#fff4d6;border-radius:3px;padding:0 .4em;font-size:.85em}.ai-box{background:#fff9e8;border:1px solid #f0d78c;padding:.7em;margin:.8em 0}\n"
                + ".error{background:#fdecec;border:1px solid #f1a9a9;padding:.6em}.sentence{font-size:1.1em}\n"
                + ".who,.next{color:#4a5568}textarea,input[type=text]{width:100%;font:inherit}button{font:inherit;padding:.4em .8em;margin:.3em .3em 0 0}\n"
                + "table.ex td{font-family:ui-monospace,monospace;font-size:13px}\n"
                + "</style></head><body>\n<h1>" + html(title) + "</h1>\n" + body + "</body></html>\n";
    }

    static String html(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    private static String url(String s) {
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static Map<String, String> query(HttpExchange ex) {
        String q = ex.getRequestURI().getRawQuery();
        return q == null ? Map.of() : parse(q);
    }

    private static Map<String, String> parse(String encoded) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String pair : encoded.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String k = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
            String v = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            out.putIfAbsent(k, v);
        }
        return out;
    }

    private static void send(HttpExchange ex, int status, String html) throws IOException {
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        ex.getResponseHeaders().set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'");
        ex.getResponseHeaders().set("X-Frame-Options", "DENY");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
