import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.regex.*;

/** Frozen public WordPress content to stock AsciiDoc; no CMS credentials or libraries. */
public class Content {
    static final Path SOURCE = Path.of("migration/source");
    static final Path PAGES = Path.of("content/modules/ROOT/pages");
    static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(30)).build();
    static final String API = "https://cometd.org/wp-json/wp/v2/";
    static final Map<String, String> DESCRIPTIONS = Map.of(
        "about", "The project, the Bayeux protocol, and the people behind CometD.",
        "messaging", "Publish-Subscribe, Peer-to-Peer, and Remote-Call messaging for your application.",
        "clustering", "Scale across nodes with Oort, Seti, distributed objects, and services.",
        "integration", "The published framework integration overview, with a route to the current reference.",
        "community", "Find the source, ask a question, report an issue, or contribute.",
        "support", "Expert help from Webtide and end-of-life binary support through its partners.",
        "test", "An unlisted legacy WordPress test page, preserved at its original address.",
        "hello-world", "The unlisted WordPress starter post, preserved at its original address.");

    public static void main(String[] args) throws Exception {
        switch (args.length == 0 ? "generate" : args[0]) {
            case "snapshot" -> snapshot();
            case "generate" -> generate();
            case "install-assets" -> installAssets();
            case "test" -> selfTest();
            default -> throw new IllegalArgumentException("Use snapshot, generate, install-assets, or test");
        }
    }

    static void snapshot() throws Exception {
        if (Files.exists(SOURCE)) throw new IOException("Snapshot exists; retain original bytes and capture a new revision separately.");
        Files.createDirectories(SOURCE);
        var requests = new ArrayList<Object>();
        for (String kind : List.of("pages", "posts", "comments", "users")) {
            int pages = 1;
            for (int page = 1; page <= pages; page++) {
                String url = API + kind + "?per_page=100&page=" + page + "&orderby=id&order=asc";
                var response = capture(url, kind + "-" + page + ".json", requests);
                pages = Integer.parseInt(response.headers().firstValue("X-WP-TotalPages").orElse("1"));
            }
        }
        var images = new TreeSet<String>();
        String home = new String(capture("https://cometd.org/", "home.html", requests).body(), StandardCharsets.UTF_8);
        collectImages(tree(home), images);
        for (String kind : List.of("pages", "posts")) for (var p : records(kind)) {
            collectImages(tree(rendered(p, "content")), images);
            if (!str(p, "slug").equals("home")) capture(str(p, "link"), str(p, "slug") + ".html", requests);
        }
        for (String url : images) capture(url, "assets/" + hash(url.getBytes(StandardCharsets.UTF_8)) + extension(url), requests);
        Files.writeString(SOURCE.resolve("requests.json"), Json.write(requests) + "\n");
        System.out.println("Captured " + requests.size() + " public responses and " + images.size() + " images.");
    }

    static HttpResponse<byte[]> capture(String url, String file, List<Object> requests) throws Exception {
        var response = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(90))
            .header("User-Agent", "CometD-website-migration/1.0").GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode() + " " + url);
        Path path = SOURCE.resolve(file); Files.createDirectories(path.getParent()); Files.write(path, response.body());
        requests.add(Map.of("url", url, "file", file, "sha256", hash(response.body()), "capturedAt", Instant.now().toString(),
            "contentType", response.headers().firstValue("Content-Type").orElse(""), "total", response.headers().firstValue("X-WP-Total").orElse(""),
            "pages", response.headers().firstValue("X-WP-TotalPages").orElse("")));
        return response;
    }

    static String extension(String url) { String p = URI.create(url).getPath(); return p.substring(p.lastIndexOf('.')); }
    static String localAsset(String url) {
        URI u = URI.create(url);
        return u.getHost().equals("cometd.org") ? u.getPath() : "/partner-assets/" + u.getPath().substring(u.getPath().lastIndexOf('/') + 1);
    }
    static void collectImages(Node n, Set<String> images) {
        if (n.tag.equals("img")) images.add(n.attr("src"));
        for (Node c : n.children) collectImages(c, images);
    }
    static void installAssets() throws Exception {
        for (Object r : array(Json.parse(Files.readString(SOURCE.resolve("requests.json"))))) {
            var row = object(r); if (!str(row, "file").startsWith("assets/")) continue;
            Path dest = Path.of("target/site" + localAsset(str(row, "url")));
            Files.createDirectories(dest.getParent()); Files.copy(SOURCE.resolve(str(row, "file")), dest, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static void generate() throws Exception {
        Files.createDirectories(PAGES);
        Path images = Path.of("content/modules/ROOT/images/source");
        Files.createDirectories(images);
        for (Object request : array(Json.parse(Files.readString(SOURCE.resolve("requests.json"))))) {
            var row = object(request);
            if (str(row, "file").startsWith("assets/")) Files.copy(SOURCE.resolve(str(row, "file")),
                images.resolve(Path.of(str(row, "file")).getFileName()), StandardCopyOption.REPLACE_EXISTING);
        }
        var manifest = new ArrayList<Object>();
        for (String kind : List.of("pages", "posts")) for (var p : records(kind)) {
            String slug = str(p, "slug"), file = slug.equals("home") ? "index.adoc" : slug + ".adoc";
            if (!slug.equals("home")) {
                if (!DESCRIPTIONS.containsKey(slug)) throw new IOException("Unreviewed page: " + slug);
                boolean legacy = Set.of("test", "hello-world").contains(slug);
                String text = "= " + decode(rendered(p, "title")) + "\n:page-description: " + DESCRIPTIONS.get(slug)
                    + "\n:page-section: " + (legacy ? "Legacy page" : "CometD project")
                    + "\n:page-source-date: " + str(p, "modified").substring(0, 10)
                    + "\n:page-source-url: " + str(p, "link")
                    + (legacy ? "\n:page-robots: noindex, follow" : "") + "\n\n";
                if (legacy) text += "NOTE: This is a legacy WordPress placeholder, preserved at its original address. It is not project news or documentation.\n\n";
                if (slug.equals("integration")) text += "NOTE: This overview was last updated in 2015. Its framework and JDK compatibility statements are historical; consult the https://docs.cometd.org/current/reference/[current reference manual] for current integration requirements.\n\n";
                if (slug.equals("messaging")) text += "NOTE: The original overview says “Push-Subscribe” in its opening sentence; it describes Publish-Subscribe below. The original wording is preserved.\n\n";
                text += convert(tree(rendered(p, "content"))).replaceAll("(?m)[ \\t]+$", "").strip() + "\n";
                Files.writeString(PAGES.resolve(file), text);
            }
            manifest.add(Map.of("id", p.get("id"), "url", p.get("link"), "guid", p.get("guid"),
                "date", p.get("date"), "dateGmt", p.get("date_gmt"), "modified", p.get("modified"),
                "author", p.get("author"), "file", file, "sha256", hash(Files.readAllBytes(PAGES.resolve(file))),
                "disposition", slug.equals("home") ? "authored landing replaces theme-only home" : Set.of("test", "hello-world").contains(slug) ? "unlisted noindex placeholder" : "stock AsciiDoc conversion"));
        }
        Files.writeString(Path.of("migration/manifest.json"), Json.write(manifest) + "\n");
        System.out.println("Generated " + manifest.size() + " route records from frozen sources.");
    }

    static String convert(Node n) {
        String inner = n.children.stream().map(Content::convert).reduce("", String::concat);
        return switch (n.tag) {
            case "root" -> inner;
            case "#text" -> escape(decode(n.text).replaceAll("\\s+", " "));
            case "h2" -> "\n\n== " + inner + "\n\n";
            case "p" -> inner.isBlank() || inner.equals(" ") ? "" : "\n\n" + inner.strip() + "\n\n";
            case "ul" -> "\n\n" + inner + "\n";
            case "li" -> "* " + inner.strip() + "\n";
            case "em", "i" -> "__" + inner + "__";
            case "strong", "b" -> "**" + inner + "**";
            case "a" -> {
                String url = n.attr("href");
                if (!url.matches("(?i)(https?://|mailto:).+")) throw new IllegalArgumentException("Unreviewed link: " + url);
                if (inner.startsWith("\n\nimage::")) yield inner.substring(0, inner.lastIndexOf(']')) + ",link=" + url + "]\n\n";
                yield "link:" + url + "[" + inner + "]";
            }
            case "img" -> {
                String url = n.attr("src"), alt = n.attr("alt");
                if (url.contains("herodevs")) alt = "HeroDevs end-of-life support";
                else if (url.contains("tuxcare")) alt = "TuxCare CometD end-of-life support";
                else if (alt.matches(".*[0-9]{4,}.*")) alt = switch (url.substring(url.lastIndexOf('/') + 1).split("-")[0]) {
                    case "mailbox" -> "Mailboxes"; case "datacenter" -> "Data center"; case "gears" -> "Interlocking gears";
                    case "network" -> "Connected network"; case "iron" -> "Ironwork"; default -> alt;
                };
                yield "\n\nimage::source/" + imageName(url) + "[" + escape(alt) + "]\n\n";
            }
            default -> throw new IllegalArgumentException("Unsupported content element: " + n.tag);
        };
    }

    static class Node {
        String tag, text = ""; Map<String, String> attrs = new LinkedHashMap<>(); List<Node> children = new ArrayList<>();
        Node(String tag) { this.tag = tag; }
        String attr(String key) { return attrs.getOrDefault(key, ""); }
    }
    static final Pattern TOKEN = Pattern.compile("(?s)<!--.*?-->|<![^>]*>|<(/?)([A-Za-z][A-Za-z0-9:_-]*)(\\s+(?:[^>\"']|\"[^\"]*\"|'[^']*')*)?\\s*/?>");
    static final Pattern ATTR = Pattern.compile("([\\w:-]+)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+)))?");
    static final Set<String> VOID = Set.of("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "wbr");
    static Node tree(String html) {
        Node root = new Node("root"); var stack = new ArrayList<Node>(); stack.add(root);
        var matcher = TOKEN.matcher(html); int pos = 0;
        while (matcher.find()) {
            if (matcher.start() > pos) text(stack.getLast(), html.substring(pos, matcher.start()));
            pos = matcher.end(); if (matcher.group(2) == null) continue;
            String tag = matcher.group(2).toLowerCase(Locale.ROOT);
            if (matcher.group(1).equals("/")) {
                for (int j = stack.size() - 1; j > 0; j--) if (stack.get(j).tag.equals(tag)) { while (stack.size() > j) stack.removeLast(); break; }
                continue;
            }
            Node node = new Node(tag); var a = ATTR.matcher(Objects.toString(matcher.group(3), ""));
            while (a.find()) node.attrs.put(a.group(1).toLowerCase(Locale.ROOT), decode(Objects.toString(a.group(2), Objects.toString(a.group(3), Objects.toString(a.group(4), "")))));
            stack.getLast().children.add(node);
            if (!VOID.contains(tag) && !matcher.group().endsWith("/>")) stack.add(node);
        }
        if (pos < html.length()) text(stack.getLast(), html.substring(pos));
        return root;
    }
    static void text(Node parent, String value) { Node n = new Node("#text"); n.text = value; parent.children.add(n); }
    static String escape(String value) {
        var out = new StringBuilder();
        for (char c : value.toCharArray()) { if ("*_`#[]{}+\\|<>.:-=~^!'(\"/&".indexOf(c) >= 0) out.append("&#").append((int)c).append(';'); else out.append(c); }
        return out.toString();
    }
    static String decode(String value) {
        new javax.swing.text.html.parser.ParserDelegator();
        var out = new StringBuilder(); var m = Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|[A-Za-z][A-Za-z0-9]+);").matcher(value); int end = 0;
        while (m.find()) {
            out.append(value, end, m.start()); String e = m.group(1), decoded = null;
            if (e.startsWith("#")) decoded = new String(Character.toChars(Integer.parseInt(e.substring(e.startsWith("#x") ? 2 : 1), e.startsWith("#x") ? 16 : 10)));
            else {
                try { var entity = javax.swing.text.html.parser.DTD.getDTD("html32").getEntity(e); if (entity != null) decoded = new String(entity.getData()); }
                catch (IOException failure) { throw new IllegalStateException("JDK HTML entity table unavailable", failure); }
            }
            out.append(decoded == null ? m.group() : decoded); end = m.end();
        }
        return out.append(value.substring(end)).toString();
    }
    @SuppressWarnings("unchecked") static Map<String, Object> object(Object value) { return (Map<String, Object>)value; }
    @SuppressWarnings("unchecked") static List<Object> array(Object value) { return (List<Object>)value; }
    static String str(Map<String, Object> row, String key) { return Objects.toString(row.get(key), ""); }
    static String rendered(Map<String, Object> row, String key) { return str(object(row.get(key)), "rendered"); }
    static String hash(byte[] value) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
    static String imageName(String url) {
        try { return hash(url.getBytes(StandardCharsets.UTF_8)) + extension(url); }
        catch (Exception failure) { throw new IllegalStateException(failure); }
    }
    static List<Map<String, Object>> records(String kind) throws Exception {
        var rows = new ArrayList<Map<String, Object>>();
        try (var paths = Files.list(SOURCE)) {
            for (Path p : paths.filter(p -> p.getFileName().toString().matches(kind + "-\\d+\\.json")).sorted().toList())
                for (Object row : array(Json.parse(Files.readString(p)))) rows.add(object(row));
        }
        return rows;
    }
    static void selfTest() {
        check(convert(tree("<p>&lt;script&gt;{x} [y] _z_ &amp; &#8217;</p>")).contains("&#123;x&#125; &#91;y&#93; &#95;z&#95; &#38; ’"), "literal markup and entities");
        check(convert(tree("<ul><li>One</li><li><em>Two</em></li></ul>")).contains("* One\n* __Two__"), "lists and emphasis");
        check(convert(tree("<p><a href=\"https://example.org/?x=1&amp;y=2\">A &amp; B</a></p>")).contains("link:https://example.org/?x=1&y=2[A &#38; B]"), "link URL and label");
        check(convert(tree("<a href=\"https://partner.example/\"><img src=\"https://jetty.org/_images/herodevs.svg\" alt=\"\"></a>")).contains("[HeroDevs end&#45;of&#45;life support"), "accessible partner logo");
        try { convert(tree("<script>alert(1)</script>")); throw new AssertionError("active HTML accepted"); } catch (IllegalArgumentException expected) { }
        try { convert(tree("<a href=\"javascript:alert(1)\">bad</a>")); throw new AssertionError("active link accepted"); } catch (IllegalArgumentException expected) { }
        System.out.println("Six conversion fixtures passed.");
    }
    static void check(boolean condition, String what) { if (!condition) throw new AssertionError(what); }

    static class Json {
        final String s; int i;
        Json(String s) { this.s = s; }
        static Object parse(String s) { var p = new Json(s); Object v = p.value(); p.ws(); if (p.i != s.length()) throw new IllegalArgumentException("Trailing JSON"); return v; }
        void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
        Object value() {
            ws(); char c = s.charAt(i);
            if (c == '"') return string();
            if (c == '{') { i++; var m = new LinkedHashMap<String, Object>(); ws(); if (s.charAt(i) == '}') { i++; return m; } do { ws(); String k = string(); ws(); take(':'); m.put(k, value()); ws(); if (s.charAt(i) == '}') { i++; return m; } take(','); } while (true); }
            if (c == '[') { i++; var a = new ArrayList<Object>(); ws(); if (s.charAt(i) == ']') { i++; return a; } do { a.add(value()); ws(); if (s.charAt(i) == ']') { i++; return a; } take(','); } while (true); }
            for (String k : List.of("true", "false", "null")) if (s.startsWith(k, i)) { i += k.length(); return k.equals("null") ? null : k.equals("true"); }
            int start = i; while (i < s.length() && "-+0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            String n = s.substring(start, i); if (n.isEmpty()) throw new IllegalArgumentException("Invalid JSON at " + i);
            if (n.contains(".") || n.contains("e") || n.contains("E")) return Double.parseDouble(n); return Long.parseLong(n);
        }
        void take(char c) { if (s.charAt(i++) != c) throw new IllegalArgumentException("Expected " + c + " at " + i); }
        String string() { take('"'); var out = new StringBuilder(); while (true) { char c = s.charAt(i++); if (c == '"') return out.toString(); if (c == '\\') { c = s.charAt(i++); switch (c) { case 'u' -> { out.append((char)Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; } case 'n' -> out.append('\n'); case 'r' -> out.append('\r'); case 't' -> out.append('\t'); case 'b' -> out.append('\b'); case 'f' -> out.append('\f'); default -> out.append(c); } } else out.append(c); } }
        static String write(Object v) {
            if (v == null) return "null";
            if (v instanceof Map<?, ?> m) { var j = new StringJoiner(",", "{", "}"); m.entrySet().stream().sorted(Comparator.comparing(e -> e.getKey().toString())).forEach(e -> j.add(write(e.getKey().toString()) + ":" + write(e.getValue()))); return j.toString(); }
            if (v instanceof Collection<?> a) { var j = new StringJoiner(",", "[", "]"); a.forEach(x -> j.add(write(x))); return j.toString(); }
            if (v instanceof Number || v instanceof Boolean) return v.toString();
            var b = new StringBuilder("\""); for (char c : v.toString().toCharArray()) { switch (c) { case '"' -> b.append("\\\""); case '\\' -> b.append("\\\\"); case '\n' -> b.append("\\n"); case '\r' -> b.append("\\r"); case '\t' -> b.append("\\t"); default -> { if (c < 32) b.append(String.format("\\u%04x", (int)c)); else b.append(c); } } } return b.append('"').toString();
        }
    }
}
