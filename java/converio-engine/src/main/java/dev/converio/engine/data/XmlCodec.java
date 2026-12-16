package dev.converio.engine.data;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.ConversionProcessingException;
import dev.converio.engine.model.ConversionModels.DataOptions;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.spi.StructuredDataCodec;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * High-fidelity, XXE-hardened XML codec implementing {@link StructuredDataCodec}.
 *
 * <p>Uses the standard {@code @attribute} / {@code #text} convention (matching C# {@code XmlData}):
 * <ul>
 *   <li>Preserves the XML root element name, attributes ({@code @name}), mixed text ({@code #text}),
 *       and EVERY repeated sibling element as a JSON array (never silently dropping duplicate siblings).</li>
 *   <li>Reversibly escapes invalid XML QName characters ({@code _xHHHH_}) on write and decodes them on read,
 *       so JSON keys with spaces or leading digits always produce valid XML 1.0 documents.</li>
 *   <li>Emits an explicit {@code <?xml version="1.0" encoding="UTF-8"?>} declaration and deterministic indentation.</li>
 * </ul>
 */
public final class XmlCodec implements StructuredDataCodec {
    private static final FormatId FORMAT = FormatId.of("xml");
    private static final String TEXT_KEY = "#text";
    private static final Pattern ESCAPED_NAME = Pattern.compile("_x([0-9A-Fa-f]{4})_");
    private final ObjectMapper jsonMapper = new ObjectMapper();

    @Override
    public FormatId format() {
        return FORMAT;
    }

    @Override
    public JsonNode read(InputStream input, DataOptions options) throws ConverioException {
        try {
            byte[] raw = stripUtf8Bom(input.readAllBytes());
            if (raw.length == 0) {
                throw new ConversionProcessingException("XML input is empty.");
            }
            DocumentBuilder builder = createSecureDocumentBuilder();
            Document doc = builder.parse(new InputSource(new ByteArrayInputStream(raw)));
            Element root = doc.getDocumentElement();
            if (root == null) {
                throw new ConversionProcessingException("XML input produced no root element.");
            }

            ObjectNode wrapper = jsonMapper.createObjectNode();
            wrapper.set(decodeXmlName(root.getTagName()), elementToJson(root, 0));
            return wrapper;
        } catch (ParserConfigurationException | SAXException | IOException ex) {
            throw new ConversionProcessingException("Invalid XML input: " + ex.getMessage(), ex);
        }
    }

    @Override
    public void write(JsonNode root, OutputStream output, DataOptions options) throws ConverioException {
        try {
            Writer writer = new OutputStreamWriter(output, StandardCharsets.UTF_8);
            writer.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
            if (options.pretty()) {
                writer.write('\n');
            }

            if (root.isObject() && root.size() == 1) {
                Map.Entry<String, JsonNode> entry = root.fields().next();
                String key = entry.getKey();
                JsonNode val = entry.getValue();
                if (!key.isEmpty() && !key.startsWith("@") && !key.startsWith("#") && !val.isArray()) {
                    writeElement(writer, key, val, options, 0);
                    if (options.pretty()) {
                        writer.write('\n');
                    }
                    writer.flush();
                    return;
                }
            }

            if (root.isArray()) {
                ObjectNode wrapper = jsonMapper.createObjectNode();
                wrapper.set(options.xmlItemName(), root);
                writeElement(writer, options.xmlRootName(), wrapper, options, 0);
            } else {
                writeElement(writer, options.xmlRootName(), root, options, 0);
            }
            if (options.pretty()) {
                writer.write('\n');
            }
            writer.flush();
        } catch (IOException ex) {
            throw new ConversionProcessingException("Failed to write XML output: " + ex.getMessage(), ex);
        }
    }

    private JsonNode elementToJson(Element element, int depth) throws ConversionProcessingException {
        if (depth > StructuredDataTreeProcessor.DEFAULT_MAX_DEPTH) {
            throw new ConversionProcessingException("XML nesting exceeds maximum allowed depth.");
        }

        NamedNodeMap attrs = element.getAttributes();
        boolean hasAttributes = attrs != null && attrs.getLength() > 0;

        boolean hasChildElements = false;
        StringBuilder textBuilder = new StringBuilder();
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            short type = child.getNodeType();
            if (type == Node.ELEMENT_NODE) {
                hasChildElements = true;
            } else if (type == Node.TEXT_NODE || type == Node.CDATA_SECTION_NODE) {
                textBuilder.append(child.getNodeValue());
            }
        }

        if (!hasAttributes && !hasChildElements) {
            if (children.getLength() == 0) {
                return NullNode.getInstance();
            }
            return TextNode.valueOf(textBuilder.toString());
        }

        ObjectNode obj = jsonMapper.createObjectNode();
        if (hasAttributes) {
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                obj.put("@" + decodeXmlName(attr.getNodeName()), attr.getNodeValue());
            }
        }

        if (!hasChildElements) {
            if (children.getLength() > 0) {
                obj.put(TEXT_KEY, textBuilder.toString());
            }
            return obj;
        }

        String trimmedMixed = textBuilder.toString().trim();
        if (!trimmedMixed.isEmpty()) {
            obj.put(TEXT_KEY, trimmedMixed);
        }

        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element childEl = (Element) child;
            String childName = decodeXmlName(childEl.getTagName());
            JsonNode childVal = elementToJson(childEl, depth + 1);
            JsonNode existing = obj.get(childName);
            if (existing == null) {
                obj.set(childName, childVal);
            } else if (existing.isArray()) {
                ((ArrayNode) existing).add(childVal);
            } else {
                ArrayNode arr = jsonMapper.createArrayNode();
                arr.add(existing);
                arr.add(childVal);
                obj.set(childName, arr);
            }
        }
        return obj;
    }

    private void writeElement(Writer writer, String rawName, JsonNode value, DataOptions options, int depth)
            throws IOException, ConversionProcessingException {
        if (depth > StructuredDataTreeProcessor.DEFAULT_MAX_DEPTH) {
            throw new ConversionProcessingException("Structured data nesting exceeds maximum XML depth.");
        }

        String tagName = encodeXmlName(rawName, options.xmlItemName());
        boolean pretty = options.pretty();
        writeIndent(writer, pretty, depth);
        writer.write('<');
        writer.write(tagName);

        if (value == null || value.isNull() || value.isMissingNode()) {
            writer.write("/>");
            return;
        }

        if (value.isValueNode()) {
            writer.write('>');
            writer.write(escapeText(value.asText()));
            writer.write("</");
            writer.write(tagName);
            writer.write('>');
            return;
        }

        if (value.isArray()) {
            if (value.isEmpty()) {
                writer.write("/>");
                return;
            }
            writer.write('>');
            for (JsonNode item : value) {
                if (pretty) {
                    writer.write('\n');
                }
                writeElement(writer, options.xmlItemName(), item, options, depth + 1);
            }
            if (pretty) {
                writer.write('\n');
                writeIndent(writer, true, depth);
            }
            writer.write("</");
            writer.write(tagName);
            writer.write('>');
            return;
        }

        // ObjectNode: emit @attributes first, then #text and child elements.
        String textContent = null;
        boolean hasChildren = false;
        Iterator<Map.Entry<String, JsonNode>> attrIt = value.fields();
        while (attrIt.hasNext()) {
            Map.Entry<String, JsonNode> entry = attrIt.next();
            String k = entry.getKey();
            JsonNode v = entry.getValue();
            if (k.startsWith("@") && k.length() > 1 && v != null && !v.isNull()) {
                writer.write(' ');
                writer.write(encodeXmlName(k.substring(1), "attr"));
                writer.write("=\"");
                writer.write(escapeAttribute(v.asText()));
                writer.write('"');
            } else if (TEXT_KEY.equals(k)) {
                textContent = (v == null || v.isNull()) ? "" : v.asText();
            } else {
                hasChildren = true;
            }
        }

        if (!hasChildren && textContent == null) {
            writer.write("/>");
            return;
        }

        writer.write('>');
        if (!hasChildren) {
            writer.write(escapeText(textContent));
            writer.write("</");
            writer.write(tagName);
            writer.write('>');
            return;
        }

        if (textContent != null && !textContent.isEmpty()) {
            if (pretty) {
                writer.write('\n');
                writeIndent(writer, true, depth + 1);
            }
            writer.write(escapeText(textContent));
        }

        Iterator<Map.Entry<String, JsonNode>> childIt = value.fields();
        while (childIt.hasNext()) {
            Map.Entry<String, JsonNode> entry = childIt.next();
            String k = entry.getKey();
            if (k.startsWith("@") || TEXT_KEY.equals(k)) {
                continue;
            }
            JsonNode v = entry.getValue();
            if (v != null && v.isArray()) {
                for (JsonNode elem : v) {
                    if (pretty) {
                        writer.write('\n');
                    }
                    writeElement(writer, k, elem, options, depth + 1);
                }
            } else {
                if (pretty) {
                    writer.write('\n');
                }
                writeElement(writer, k, v, options, depth + 1);
            }
        }

        if (pretty) {
            writer.write('\n');
            writeIndent(writer, true, depth);
        }
        writer.write("</");
        writer.write(tagName);
        writer.write('>');
    }

    private static DocumentBuilder createSecureDocumentBuilder() throws ParserConfigurationException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        factory.setIgnoringComments(true);
        return factory.newDocumentBuilder();
    }

    /**
     * Encodes any string into a guaranteed valid XML 1.0 Name using reversible {@code _xHHHH_} escapes.
     */
    static String encodeXmlName(String raw, String fallback) {
        if (raw == null || raw.isEmpty()) {
            return fallback;
        }
        StringBuilder sb = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            boolean valid = (i == 0) ? isNameStartChar(c) : isNameChar(c);
            if (valid) {
                sb.append(c);
            } else {
                sb.append(String.format("_x%04X_", (int) c));
            }
        }
        return sb.isEmpty() ? fallback : sb.toString();
    }

    static String decodeXmlName(String name) {
        if (name == null || !name.contains("_x")) {
            return name;
        }
        Matcher m = ESCAPED_NAME.matcher(name);
        StringBuilder sb = new StringBuilder(name.length());
        while (m.find()) {
            char decoded = (char) Integer.parseInt(m.group(1), 16);
            m.appendReplacement(sb, Matcher.quoteReplacement(String.valueOf(decoded)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static boolean isNameStartChar(char c) {
        return (c >= 'A' && c <= 'Z')
                || (c >= 'a' && c <= 'z')
                || c == '_' || c == ':'
                || (c >= 0x00C0 && c <= 0x00D6)
                || (c >= 0x00D8 && c <= 0x00F6)
                || (c >= 0x00F8 && c <= 0x02FF)
                || (c >= 0x0370 && c <= 0x037D)
                || (c >= 0x037F && c <= 0x1FFF)
                || (c >= 0x200C && c <= 0x200D)
                || (c >= 0x2070 && c <= 0x218F)
                || (c >= 0x2C00 && c <= 0x2FEF)
                || (c >= 0x3001 && c <= 0xD7FF)
                || (c >= 0xF900 && c <= 0xFDCF)
                || (c >= 0xFDF0 && c <= 0xFFFD);
    }

    private static boolean isNameChar(char c) {
        return isNameStartChar(c)
                || (c >= '0' && c <= '9')
                || c == '-' || c == '.' || c == 0x00B7
                || (c >= 0x0300 && c <= 0x036F)
                || (c >= 0x203F && c <= 0x2040);
    }

    private static void writeIndent(Writer writer, boolean pretty, int depth) throws IOException {
        if (!pretty || depth <= 0) {
            return;
        }
        for (int i = 0; i < depth; i++) {
            writer.write("  ");
        }
    }

    private static String escapeText(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                default -> {
                    if (isValidXmlChar(c)) {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    private static String escapeAttribute(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> {
                    if (isValidXmlChar(c)) {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    private static boolean isValidXmlChar(char c) {
        return c == 0x09 || c == 0x0A || c == 0x0D || (c >= 0x20 && c <= 0xD7FF) || (c >= 0xE000 && c <= 0xFFFD);
    }

    static byte[] stripUtf8Bom(byte[] bytes) {
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF) {
            byte[] stripped = new byte[bytes.length - 3];
            System.arraycopy(bytes, 3, stripped, 0, stripped.length);
            return stripped;
        }
        return bytes;
    }
}
