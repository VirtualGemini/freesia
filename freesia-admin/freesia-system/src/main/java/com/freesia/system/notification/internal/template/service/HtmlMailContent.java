package com.freesia.system.notification.internal.template.service;

import org.jsoup.nodes.*;
import org.jsoup.parser.Parser;

import java.util.*;
import java.util.regex.Pattern;

import static com.freesia.system.notification.internal.template.dto.TemplateErrors.*;
import static com.freesia.system.notification.internal.template.service.TemplateVariables.*;

/** Local HTML5 parsing only. Validate the original tree; never clean and save a different document. */
public final class HtmlMailContent {
    private static final Set<String> TAGS = Set.of("html", "head", "meta", "title", "body", "main", "section", "article", "header", "footer",
            "div", "span", "p", "h1", "h2", "h3", "h4", "h5", "h6", "br", "hr", "a", "img", "b", "strong", "i", "em", "u", "s", "del", "ins",
            "small", "big", "sub", "sup", "mark", "font", "center", "blockquote", "q", "pre", "code", "kbd", "samp", "ul", "ol", "li", "dl", "dt", "dd",
            "table", "caption", "colgroup", "col", "thead", "tbody", "tfoot", "tr", "th", "td", "figure", "figcaption", "address", "abbr", "bdi", "bdo", "wbr");
    private static final Set<String> ATTRS = Set.of("id", "class", "lang", "dir", "style", "title", "role", "align", "valign", "hidden", "width", "height",
            "bgcolor", "border", "cellspacing", "cellpadding", "colspan", "rowspan", "scope", "abbr", "nowrap", "start", "reversed");
    private static final Set<String> ACTIVE_URL = Set.of("javascript", "vbscript", "livescript", "mocha", "blob", "filesystem", "view-source", "jar");
    private static final Pattern SCHEME = Pattern.compile("^([a-zA-Z][a-zA-Z0-9+.-]*):");
    private static final Pattern RASTER_DATA = Pattern.compile("data:image/(?:png|gif|jpeg|webp);base64,[a-z0-9+/=]*", Pattern.CASE_INSENSITIVE);
    private final TemplateVariables variables;
    private final Set<String> bodyKeys = new HashSet<>();
    private final LimitedText text = new LimitedText();
    private int remainingNodeText = BODY_LIMIT;

    /** jsoup can stream serialized (escaped) output here, rather than allocating an oversized HTML string. */
    private static final class LimitedText implements Appendable {
        private final StringBuilder value = new StringBuilder();
        private void reserve(int chars) { if (chars > BODY_LIMIT - value.length()) throw invalid("BODY_SIZE"); }
        @Override public LimitedText append(CharSequence s) { return append(s, 0, s.length()); }
        @Override public LimitedText append(CharSequence s, int from, int to) {
            reserve(to - from); value.append(s, from, to); return this;
        }
        @Override public LimitedText append(char c) { reserve(1); value.append(c); return this; }
        int length() { return value.length(); }
        boolean endsInNewline() { return value.isEmpty() || value.charAt(value.length() - 1) == '\n'; }
        boolean matchesSuffix(int start, String other) {
            if (length() - start != other.length()) return false;
            for (int i=0; i<other.length(); i++) if (value.charAt(start+i)!=other.charAt(i)) return false;
            return true;
        }
        @Override public String toString() { return value.toString(); }
    }

    private HtmlMailContent(TemplateVariables variables) { this.variables = variables; }
    record Parts(String html, String text, Set<String> readableKeys) {}

    /** Delivery seam for direct (non-template) HTML. It does not interpolate the caller's text. */
    public static String plainText(String html) { return parse(html, null).text(); }

    static Parts parse(String html, TemplateVariables variables) {
        if (!hasText(html)) throw invalid("BODY_REQUIRED");
        if (html.length() > BODY_LIMIT) throw invalid("BODY_SIZE");
        if (html.indexOf('\0') >= 0) throw unsafe("HTML_SYNTAX");
        boolean documentInput = html.stripLeading().toLowerCase(Locale.ROOT).startsWith("<!doctype")
                || html.stripLeading().toLowerCase(Locale.ROOT).startsWith("<html");
        Parser parser = Parser.htmlParser().setTrackErrors(1);
        Document doc = parser.parseInput(html, ""); // never use a URL or fetch resources
        if (!parser.getErrors().isEmpty()) throw unsafe("HTML_SYNTAX");
        doc.outputSettings().prettyPrint(false);
        HtmlMailContent output = new HtmlMailContent(variables);
        output.visit(doc, new Visibility(false, true, false, "black", "white"), 0);
        String plain = output.text.toString();
        if (!hasText(plain)) throw invalid("READABLE_BODY");
        LimitedText serialized = new LimitedText();
        if (documentInput) doc.outerHtml(serialized); else doc.body().html(serialized);
        return new Parts(serialized.toString(), plain, Set.copyOf(output.bodyKeys));
    }

    private record Visibility(boolean body, boolean visible, boolean witness, String foreground, String background) {}

    private void visit(Node node, Visibility parent, int depth) {
        if (depth > 128) throw unsafe("HTML_DEPTH");
        if (node instanceof Document) { for (Node child : node.childNodes()) visit(child, parent, depth + 1); return; }
        if (node instanceof DocumentType d) {
            if (!"html".equalsIgnoreCase(d.name()) || !d.publicId().isEmpty() || !d.systemId().isEmpty()) throw unsafe("DOCTYPE");
        } else if (node instanceof Comment c) {
            if (variables != null) noPlaceholder(c.getData());
            String comment = c.getData().stripLeading().toLowerCase(Locale.ROOT);
            if (comment.startsWith("[if") || comment.startsWith("<![endif") || c.isXmlDeclaration()) throw unsafe("CONDITIONAL_MARKUP");
        } else if (node instanceof TextNode t) {
            String value = t.getWholeText();
            if (variables != null) {
                if (!parent.body()) noPlaceholder(value);
                else {
                    value = variables.substitute(value, parent.witness() ? bodyKeys : new HashSet<>(), remainingNodeText, "BODY_SIZE");
                    remainingNodeText -= value.length();
                    t.text(value); // serialize as a text node, not markup. Never reparse interpolated values.
                }
            }
            if (parent.body() && parent.visible()) text.append(value);
        } else if (node instanceof Element e) {
            String tag = e.normalName();
            if (!TAGS.contains(tag)) throw unsafe("HTML_ELEMENT");
            checkAttributes(e, tag);
            var style = MailStyle.parse(e.attr("style"));
            boolean body = tag.equals("body") || parent.body();
            boolean visible = parent.visible() && !e.hasAttr("hidden") && !MailStyle.hidden(style);
            String fg = style.getOrDefault("color", e.hasAttr("color") ? e.attr("color") : parent.foreground());
            String bg = style.getOrDefault("background-color", style.getOrDefault("background", e.hasAttr("bgcolor") ? e.attr("bgcolor") : parent.background()));
            boolean witness = (parent.witness() || tag.equals("body")) && visible && !tag.equals("a") && !MailStyle.uncertain(style)
                    && !e.attr("aria-hidden").equalsIgnoreCase("true") && MailStyle.contrasts(fg, bg);
            var here = new Visibility(body, visible, witness, fg, bg);
            boolean show = body && visible;
            boolean block = e.isBlock() || tag.equals("td") || tag.equals("th");
            if (show && block) line();
            if (show && tag.equals("br")) text.append('\n');
            if (show && tag.equals("li")) text.append("• ");
            if (show && tag.equals("img")) text.append(e.attr("alt"));
            int start = text.length();
            for (Node child : e.childNodes()) visit(child, here, depth + 1);
            if (show && tag.equals("a") && !e.attr("href").isBlank() && !text.matchesSuffix(start, e.attr("href")))
                text.append(" (").append(e.attr("href")).append(')');
            if (show && block) line();
        } else throw unsafe("HTML_NODE");
    }

    private void line() { if (!text.endsInNewline()) text.append('\n'); }

    private void checkAttributes(Element e, String tag) {
        if (tag.equals("meta")) {
            if (e.hasAttr("http-equiv") || !(e.attr("charset").equalsIgnoreCase("utf-8") || e.attr("name").equalsIgnoreCase("viewport"))) throw unsafe("META");
        }
        for (Attribute attr : e.attributes()) {
            String k = attr.getKey().toLowerCase(Locale.ROOT), value = attr.getValue();
            if (variables != null) { noPlaceholder(k); noPlaceholder(value); }
            if (k.startsWith("on")) throw unsafe("EVENT_ATTRIBUTE");
            if (k.equals("href") && tag.equals("a") || k.equals("src") && tag.equals("img")) { checkUrl(value, tag); continue; }
            if (!(ATTRS.contains(k) || k.startsWith("aria-") || (tag.equals("meta") && Set.of("name", "content", "charset").contains(k))
                    || (tag.equals("a") && Set.of("name", "target", "rel", "download").contains(k)) || (tag.equals("img") && k.equals("alt"))
                    || (tag.equals("font") && Set.of("face", "color", "size").contains(k)))) throw unsafe("HTML_ATTRIBUTE");
        }
    }

    private static void checkUrl(String value, String tag) {
        // Check the parsed attribute (entities already decoded) and URL-parser whitespace rules. Never resolve it.
        if (value.codePoints().anyMatch(Character::isISOControl)) throw unsafe("URL_CONTROL");
        String url = value.strip();
        var m = SCHEME.matcher(url);
        if (!m.find()) return; // includes relative, fragment, empty, and network-path references
        String scheme = m.group(1).toLowerCase(Locale.ROOT);
        if (ACTIVE_URL.contains(scheme) || scheme.equals("data") && !(tag.equals("img") && RASTER_DATA.matcher(url).matches()))
            throw unsafe("EXECUTABLE_URL");
    }
}
