package org.haruyq.mediasystems.playback;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Local manifests refer directly to the origin; they never contain API media/proxy URLs. */
public final class NativeMedia {
    private NativeMedia() {}

    public static String text(JsonObject object, String name, String fallback) {
        JsonElement value = object.get(name);
        return value == null || value.isJsonNull() ? fallback : value.getAsString();
    }

    public static URI origin(JsonObject track) {
        URI uri = URI.create(text(track, "url", ""));
        if (uri.getHost() == null || uri.getRawUserInfo() != null
                || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())))
            throw new IllegalArgumentException("Invalid origin media URL");
        return uri;
    }

    public static List<JsonObject> tracks(JsonObject response) {
        List<JsonObject> result = new ArrayList<>();
        if (response.has("video") && !response.get("video").isJsonNull()) result.add(response.getAsJsonObject("video"));
        if (response.has("audio")) for (JsonElement audio : response.getAsJsonArray("audio")) result.add(audio.getAsJsonObject());
        return result;
    }

    /** Headers that media requests may carry without sharing authentication. */
    static boolean forwarded(String name) {
        return name.equalsIgnoreCase("User-Agent") || name.equalsIgnoreCase("Referer");
    }

    @Deprecated
    public static List<String> httpOptions(List<JsonObject> tracks) {
        List<String> options = new ArrayList<>();
        httpHeaders(tracks).forEach((name,value) -> options.add(":" + (name.equals("referer") ? "http-referrer" : "http-user-agent") + "=" + value));
        return options;
    }

    /** The User-Agent and Referer the tracks need, with lower-case names. */
    public static Map<String,String> httpHeaders(List<JsonObject> tracks) {
        Map<String,String> common = new LinkedHashMap<>();
        for (JsonObject track : tracks) {
            if (!track.has("headers")) continue;
            for (var entry : track.getAsJsonObject("headers").entrySet()) {
                String name = entry.getKey().toLowerCase(java.util.Locale.ROOT);
                String value = entry.getValue().getAsString();
                if (value.chars().anyMatch(c -> c < 32 || c == 127)) throw new IllegalArgumentException("Invalid playback header");
                if (forwarded(name)) {
                    String previous = common.putIfAbsent(name, value);
                    if (previous != null && !previous.equals(value))
                        throw new IllegalArgumentException("Origin tracks require incompatible playback headers");
                }
                if (name.equals("authorization") || name.equals("cookie"))
                    throw new IllegalArgumentException("Shared authentication must not be returned to clients");
            }
        }
        return common;
    }

    static void checkHeaders(Map<String, String> headers) {
        for (var entry : headers.entrySet()) {
            if (!forwarded(entry.getKey()) || entry.getValue().chars().anyMatch(c -> c < 32 || c == 127)) {
                throw new IllegalArgumentException("Invalid playback header");
            }
        }
    }

    public static String dash(JsonObject response) {
        double duration = response.has("duration") && !response.get("duration").isJsonNull() ? response.get("duration").getAsDouble() : 0;
        if (!Double.isFinite(duration) || duration <= 0) throw new IllegalArgumentException("Native DASH requires a finite duration");
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" type=\"static\" minBufferTime=\"PT1S\" mediaPresentationDuration=\"PT")
                .append(duration).append("S\" profiles=\"urn:mpeg:dash:profile:isoff-on-demand:2011\"><Period start=\"PT0S\" duration=\"PT").append(duration).append("S\">");
        int index = 0;
        for (JsonObject track : tracks(response)) {
            String kind = text(track, "kind", "video");
            if (kind.equals("muxed")) throw new IllegalArgumentException("Muxed tracks must be opened directly");
            String range = text(track, "index_range", "");
            String init = text(track, "init_range", "");
            if (!range.matches("[0-9]+-[0-9]+") || !init.matches("[0-9]+-[0-9]+"))
                throw new IllegalArgumentException("Missing native DASH segment index");
            xml.append("<AdaptationSet segmentAlignment=\"true\" contentType=\"").append(kind.equals("audio") ? "audio" : "video").append("\" mimeType=\"")
                    .append(escape(text(track,"mime",kind.equals("audio") ? "audio/mp4" : "video/mp4"))).append("\"");
            String language = text(track,"language","");
            if (!language.isBlank()) xml.append(" lang=\"").append(escape(language)).append("\"");
            xml.append("><Representation id=\"").append(++index).append("\" bandwidth=\"").append(text(track,"bandwidth","1000000")).append("\"");
            String codec = text(track,"codec","");
            if (!codec.isBlank()) xml.append(" codecs=\"").append(escape(codec)).append("\"");
            for (String dimension : List.of("width", "height")) {
                String value = text(track,dimension,"");
                if (value.matches("[0-9]+") && !value.equals("0")) xml.append(" ").append(dimension).append("=\"").append(value).append("\"");
            }
            JsonObject list = track.getAsJsonObject("segment_list");
            if (list == null) throw new IllegalArgumentException("Missing explicit DASH segments");
            xml.append("><BaseURL>").append(escape(origin(track).toASCIIString())).append("</BaseURL><SegmentList timescale=\"")
                    .append(list.get("timescale").getAsLong()).append("\"><Initialization range=\"").append(init).append("\"/><SegmentTimeline>");
            for (JsonElement item : list.getAsJsonArray("segments")) {
                JsonObject segment = item.getAsJsonObject();
                xml.append("<S t=\"").append(segment.get("time").getAsLong()).append("\" d=\"").append(segment.get("duration").getAsLong()).append("\"/>");
            }
            xml.append("</SegmentTimeline>");
            for (JsonElement item : list.getAsJsonArray("segments")) {
                JsonObject segment = item.getAsJsonObject();
                xml.append("<SegmentURL mediaRange=\"").append(segment.get("offset").getAsLong()).append('-')
                        .append(Math.addExact(segment.get("offset").getAsLong(), segment.get("size").getAsLong()) - 1).append("\"/>");
            }
            xml.append("</SegmentList></Representation></AdaptationSet>");
        }
        return xml.append("</Period></MPD>\n").toString();
    }

    /** Materialize SIDX references as explicit byte ranges. */
    public static JsonObject segmentList(byte[] data, long boxStart, long boxEnd) {
        ByteBuffer bytes = ByteBuffer.wrap(data);
        bytes.position(Math.toIntExact(boxStart));
        long size = Integer.toUnsignedLong(bytes.getInt()); bytes.getInt();
        if (size == 1) bytes.getLong();
        int version = Byte.toUnsignedInt(bytes.get()); bytes.position(bytes.position() + 3);
        bytes.getInt(); long timescale = Integer.toUnsignedLong(bytes.getInt());
        if (timescale == 0 || version > 1) throw new IllegalArgumentException("Invalid SIDX timescale or version");
        long time = version == 0 ? Integer.toUnsignedLong(bytes.getInt()) : bytes.getLong();
        long firstOffset = version == 0 ? Integer.toUnsignedLong(bytes.getInt()) : bytes.getLong();
        bytes.getShort(); int count = Short.toUnsignedInt(bytes.getShort());
        if (count == 0 || bytes.position() + (long)count * 12 > boxEnd + 1) throw new IllegalArgumentException("Truncated SIDX references");
        long offset = Math.addExact(boxEnd + 1, firstOffset);
        if (time < 0 || firstOffset < 0) throw new IllegalArgumentException("SIDX offset overflow");
        JsonArray segments = new JsonArray();
        for (int i = 0; i < count; i++) {
            long reference = Integer.toUnsignedLong(bytes.getInt());
            long duration = Integer.toUnsignedLong(bytes.getInt()); bytes.getInt();
            if ((reference & 0x80000000L) != 0 || reference == 0 || duration == 0)
                throw new IllegalArgumentException("Unsupported hierarchical or empty SIDX reference");
            JsonObject segment = new JsonObject();
            segment.addProperty("time", time); segment.addProperty("duration", duration);
            segment.addProperty("offset", offset); segment.addProperty("size", reference); segments.add(segment);
            offset = Math.addExact(offset, reference); time = Math.addExact(time, duration);
        }
        JsonObject result = new JsonObject(); result.addProperty("timescale", timescale); result.add("segments", segments);
        return result;
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }

    /** Bilibili's caption JSON as WebVTT, converted here rather than fetched through the API. */
    public static String bilibiliVtt(String json) {
        var root = JsonParser.parseString(json).getAsJsonObject();
        StringBuilder out = new StringBuilder("WEBVTT\n\n");
        int count = 0;
        for (JsonElement value : root.getAsJsonArray("body")) {
            var cue = value.getAsJsonObject();
            double start = cue.get("from").getAsDouble(), end = cue.get("to").getAsDouble();
            if (!Double.isFinite(start) || !Double.isFinite(end) || start < 0 || end <= start) continue;
            String text = cue.get("content").getAsString().replace("\r", "").replace("-->", "→");
            out.append(++count).append('\n').append(vttTime(start)).append(" --> ").append(vttTime(end)).append('\n').append(text).append("\n\n");
        }
        return out.toString();
    }

    static String ttmlAss(String xml) throws IOException {
        if (xml.length() > 2 * 1024 * 1024) throw new IOException("TTML captions are too large");
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            var root = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml))).getDocumentElement();
            if (!"tt".equals(root.getLocalName())) throw new IOException("Invalid TTML document");
            return new Ttml(root).convert(root);
        } catch (IOException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IOException("Could not read TTML captions");
        }
    }

    private static final class Ttml {
        private static final String STYLE = "http://www.w3.org/ns/ttml#styling";
        private static final String PARAMETER = "http://www.w3.org/ns/ttml#parameter";
        private final Map<String, Element> styles = new LinkedHashMap<>();
        private final StringBuilder out = new StringBuilder();
        private final double rate, ticks, subframes;
        private int work;

        Ttml(Element root) {
            double frameRate = number(root.getAttributeNS(PARAMETER, "frameRate"), 30);
            String[] multiplier = root.getAttributeNS(PARAMETER, "frameRateMultiplier").strip().split("\\s+");
            if (multiplier.length == 2) frameRate *= number(multiplier[0], 1) / number(multiplier[1], 1);
            rate = frameRate;
            subframes = number(root.getAttributeNS(PARAMETER, "subFrameRate"), 1);
            ticks = number(root.getAttributeNS(PARAMETER, "tickRate"), rate * subframes);
            var nodes = root.getElementsByTagNameNS("*", "style");
            for (int i = 0; i < nodes.getLength(); i++) {
                Element style = (Element) nodes.item(i);
                styles.put(style.getAttributeNS(XMLConstants.XML_NS_URI, "id"), style);
            }
            nodes = root.getElementsByTagNameNS("*", "region");
            for (int i = 0; i < nodes.getLength(); i++) {
                Element region = (Element) nodes.item(i);
                styles.put(region.getAttributeNS(XMLConstants.XML_NS_URI, "id"), region);
            }
        }

        String convert(Element root) {
            out.append("[Script Info]\nScriptType: v4.00+\nPlayResX: 1920\nPlayResY: 1080\nWrapStyle: 0\n\n")
                    .append("[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n")
                    .append("Style: Default,sans-serif,54,&H00FFFFFF,&H00FFFFFF,&H00000000,&H80000000,0,0,0,0,100,100,0,0,1,2,0,2,20,20,40,1\n\n")
                    .append("[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n");
            visit(root, 0, Double.POSITIVE_INFINITY, Map.of(), 0);
            return out.toString();
        }

        private double visit(Element node, double base, double inheritedEnd, Map<String, String> inherited, int depth) {
            checkBudget();
            if (depth > 64) return base;
            double start = base + time(node.getAttribute("begin"), 0);
            double end = Math.min(inheritedEnd, base + time(node.getAttribute("end"), Double.POSITIVE_INFINITY));
            end = Math.min(end, start + time(node.getAttribute("dur"), Double.POSITIVE_INFINITY));
            Map<String, String> style = style(node, inherited, 0);
            if ("p".equals(node.getLocalName())) {
                if (Double.isFinite(start) && Double.isFinite(end) && start >= 0 && end > start) {
                    var boundaries = new java.util.TreeSet<Double>();
                    boundaries.add(start);
                    boundaries.add(end);
                    intervals(node, start, end, boundaries, depth);
                    Double previous = null;
                    for (double boundary : boundaries) {
                        if (previous != null && boundary > previous) {
                            String text = text(node, style, depth, previous, start, end, false).strip();
                            if (!text.isEmpty()) out.append("Dialogue: 0,").append(assTime(previous)).append(',').append(assTime(boundary))
                                    .append(",Default,,0,0,0,,").append(tags(style)).append(text).append('\n');
                        }
                        previous = boundary;
                    }
                }
                return Double.isFinite(end) ? end : start;
            }
            boolean sequential = "seq".equals(node.getAttribute("timeContainer"));
            double cursor = start, childEnd = start;
            for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
                if (!(child instanceof Element element) || "head".equals(element.getLocalName())) continue;
                childEnd = Math.max(childEnd, visit(element, sequential ? cursor : start, end, style, depth + 1));
                if (sequential) cursor = childEnd;
            }
            return Double.isFinite(end) ? end : childEnd;
        }

        private Map<String, String> style(Element node, Map<String, String> inherited, int depth) {
            checkBudget();
            Map<String, String> value = new LinkedHashMap<>(inherited);
            if (depth > 16) return value;
            for (String reference : (node.getAttribute("region") + " " + node.getAttribute("style")).strip().split("\\s+")) {
                Element found = styles.get(reference);
                if (found != null && found != node) value.putAll(style(found, value, depth + 1));
            }
            var attributes = node.getAttributes();
            for (int i = 0; i < attributes.getLength(); i++) {
                Node attribute = attributes.item(i);
                if (STYLE.equals(attribute.getNamespaceURI())) value.put(attribute.getLocalName(), attribute.getNodeValue());
            }
            return value;
        }

        private void intervals(Element node, double start, double end, java.util.Set<Double> boundaries, int depth) {
            checkBudget();
            if (depth > 64) return;
            for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
                if (!(child instanceof Element element)) continue;
                double from = start + time(element.getAttribute("begin"), 0);
                double until = Math.min(end, start + time(element.getAttribute("end"), Double.POSITIVE_INFINITY));
                until = Math.min(until, from + time(element.getAttribute("dur"), Double.POSITIVE_INFINITY));
                if (from >= start && from < end && until > from) {
                    boundaries.add(from);
                    boundaries.add(until);
                    intervals(element, from, until, boundaries, depth + 1);
                }
            }
        }

        private String text(Element node, Map<String, String> inherited, int depth, double at, double start, double end,
                            boolean preserve) {
            if (depth > 64) return "";
            checkBudget();
            StringBuilder value = new StringBuilder();
            String space = node.getAttributeNS(XMLConstants.XML_NS_URI, "space");
            preserve = "preserve".equals(space) || space.isEmpty() && preserve;
            for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
                checkBudget();
                if (child instanceof Element element) {
                    double from = start + time(element.getAttribute("begin"), 0);
                    double until = Math.min(end, start + time(element.getAttribute("end"), Double.POSITIVE_INFINITY));
                    until = Math.min(until, from + time(element.getAttribute("dur"), Double.POSITIVE_INFINITY));
                    if (at < from || at >= until) continue;
                    if ("br".equals(element.getLocalName())) {
                        value.append("\\N");
                    } else {
                        Map<String, String> own = style(element, inherited, 0);
                        if (!"none".equals(own.get("display")) && !"hidden".equals(own.get("visibility"))) {
                            value.append(tags(own)).append(text(element, own, depth + 1, at, from, until, preserve)).append(tags(inherited));
                        }
                    }
                } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                    String content = child.getNodeValue();
                    if (!preserve) content = content.replaceAll("\\s+", " ");
                    value.append(content.replace("\\", "\\\\").replace("{", "\\{").replace("}", "\\}"));
                }
            }
            return value.toString();
        }

        private void checkBudget() {
            if (++work > 2_000_000 || out.length() > 1_048_576) {
                throw new IllegalArgumentException("TTML captions are too complex");
            }
        }

        private static String tags(Map<String, String> style) {
            StringBuilder value = new StringBuilder("{\\rDefault");
            if ("bold".equals(style.get("fontWeight"))) value.append("\\b1");
            if ("italic".equals(style.get("fontStyle"))) value.append("\\i1");
            if ("underline".equals(style.get("textDecoration"))) value.append("\\u1");
            String color = style.getOrDefault("color", "");
            color = switch (color.toLowerCase(Locale.ROOT)) {
                case "white" -> "#ffffff";
                case "black" -> "#000000";
                case "red" -> "#ff0000";
                case "green" -> "#008000";
                case "lime" -> "#00ff00";
                case "blue" -> "#0000ff";
                case "yellow" -> "#ffff00";
                case "cyan", "aqua" -> "#00ffff";
                case "magenta", "fuchsia" -> "#ff00ff";
                case "transparent" -> "#00000000";
                default -> color;
            };
            if (color.matches("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?")) {
                value.append("\\c&H").append(color, 5, 7).append(color, 3, 5).append(color, 1, 3).append('&');
                if (color.length() == 9) value.append(String.format(Locale.ROOT, "\\1a&H%02X&", 255 - Integer.parseInt(color.substring(7), 16)));
            }
            String size = style.getOrDefault("fontSize", "");
            if (size.matches("[0-9]+(?:\\.[0-9]+)?(?:px|%)")) {
                double height = Double.parseDouble(size.substring(0, size.endsWith("px") ? size.length() - 2 : size.length() - 1));
                value.append("\\fs").append(Math.min(1080, height * (size.endsWith("%") ? .54 : 1)));
            }
            String horizontal = style.getOrDefault("textAlign", "center"), vertical = style.getOrDefault("displayAlign", "after");
            int column = switch (horizontal) { case "left", "start" -> 1; case "right", "end" -> 3; default -> 2; };
            int row = switch (vertical) { case "before" -> 6; case "center" -> 3; default -> 0; };
            value.append("\\an").append(column + row);
            String[] origin = style.getOrDefault("origin", "").split("\\s+");
            String[] extent = style.getOrDefault("extent", "100% 100%").split("\\s+");
            if (origin.length == 2 && extent.length == 2 && origin[0].endsWith("%") && origin[1].endsWith("%")
                    && extent[0].endsWith("%") && extent[1].endsWith("%")) {
                try {
                    double x = Double.parseDouble(origin[0].replace("%", "")) * 19.2;
                    double y = Double.parseDouble(origin[1].replace("%", "")) * 10.8;
                    x += Double.parseDouble(extent[0].replace("%", "")) * 19.2 * (column - 1) / 2;
                    y += Double.parseDouble(extent[1].replace("%", "")) * 10.8 * (row == 6 ? 0 : row == 3 ? .5 : 1);
                    if (Double.isFinite(x) && Double.isFinite(y)) value.append("\\pos(").append(Math.round(x)).append(',').append(Math.round(y)).append(')');
                } catch (NumberFormatException invalid) {
                }
            }
            return value.append('}').toString();
        }

        private double time(String text, double fallback) {
            if (text.isBlank()) return fallback;
            try {
                String[] clock = text.split(":");
                double seconds;
                if (clock.length == 3 || clock.length == 4) {
                    seconds = Double.parseDouble(clock[0]) * 3600 + Double.parseDouble(clock[1]) * 60 + Double.parseDouble(clock[2]);
                    if (clock.length == 4) {
                        String[] frames = clock[3].split("\\.");
                        seconds += Double.parseDouble(frames[0]) / rate;
                        if (frames.length == 2) seconds += Double.parseDouble(frames[1]) / subframes / rate;
                    }
                } else {
                    var match = java.util.regex.Pattern.compile("([0-9]+(?:\\.[0-9]+)?)(h|ms|m|s|f|t)").matcher(text);
                    if (!match.matches()) return fallback;
                    seconds = Double.parseDouble(match.group(1)) * switch (match.group(2)) {
                        case "h" -> 3600;
                        case "m" -> 60;
                        case "ms" -> .001;
                        case "f" -> 1 / rate;
                        case "t" -> 1 / ticks;
                        default -> 1;
                    };
                }
                return Double.isFinite(seconds) && seconds >= 0 ? seconds : fallback;
            } catch (NumberFormatException invalid) {
                return fallback;
            }
        }

        private static double number(String value, double fallback) {
            try {
                double parsed = Double.parseDouble(value);
                return Double.isFinite(parsed) && parsed > 0 ? parsed : fallback;
            } catch (NumberFormatException invalid) {
                return fallback;
            }
        }

        private static String assTime(double seconds) {
            long centiseconds = Math.round(seconds * 100);
            return String.format(Locale.ROOT, "%d:%02d:%02d.%02d", centiseconds / 360000, centiseconds / 6000 % 60,
                    centiseconds / 100 % 60, centiseconds % 100);
        }
    }
    private static String vttTime(double seconds) {
        long ms = Math.round(seconds * 1000);
        return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000);
    }
}
