package com.nakshatra.resume.service;

import com.nakshatra.common.exception.InvalidRequestException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.zip.CRC32;
import java.util.zip.ZipFile;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdfparser.PDFParser;
import org.springframework.beans.factory.annotation.Value;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

@Component
@ResumeStorageEnabled
public class ResumeUploadValidator {
    private static final String PDF = "application/pdf";
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String MAIN_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";
    private static final int MAX_EXPANDED = 25 * 1024 * 1024;
    private final int maxBytes;

    public ResumeUploadValidator(@Value("${spring.servlet.multipart.max-file-size}") DataSize maximum) {
        maxBytes = Math.toIntExact(maximum.toBytes());
        if (maxBytes <= 0 || maxBytes == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Set a positive, bounded resume file size");
        }
    }

    public record Upload(String filename, String contentType, byte[] bytes) {}

    public Upload validate(MultipartFile file) throws IOException {
        if (file.isEmpty()) throw invalid("Choose a non-empty resume file");
        if (file.getSize() > maxBytes) throw invalid("Resume file exceeds the upload limit");

        String filename = file.getOriginalFilename();
        if (filename == null) throw invalid("A resume filename is required");
        filename = Normalizer.normalize(filename, Normalizer.Form.NFC).strip();
        if (filename.length() > 200 || filename.startsWith(".") || filename.matches("(?s).*[\\\\/:\\p{C}].*")) {
            throw invalid("Invalid resume filename");
        }
        String lower = filename.toLowerCase(Locale.ROOT);
        String type;
        if (lower.endsWith(".pdf")) type = PDF;
        else if (lower.endsWith(".docx")) type = DOCX;
        else throw invalid("Upload a PDF or DOCX file");
        if (!type.equalsIgnoreCase(file.getContentType())) throw invalid("File type does not match its extension");

        byte[] bytes;
        try (var input = file.getInputStream()) {
            bytes = input.readNBytes(maxBytes + 1);
        }
        if (bytes.length > maxBytes) throw invalid("Resume file exceeds the upload limit");
        if (bytes.length == 0) throw invalid("Choose a non-empty resume file");

        if (PDF.equals(type)) {
            if (!isPdf(bytes)) throw invalid("Invalid PDF document");
        } else if (!isDocx(bytes)) {
            throw invalid("Invalid or unsupported DOCX document");
        }
        return new Upload(filename, type, bytes);
    }

    private boolean isPdf(byte[] bytes) {
        if (bytes.length < 8 || !new String(bytes, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-")) {
            return false;
        }
        String tail = new String(bytes, Math.max(0, bytes.length - 1024), Math.min(bytes.length, 1024),
                StandardCharsets.ISO_8859_1);
        if (!tail.stripTrailing().endsWith("%%EOF")) return false;
        try (var input = new RandomAccessReadBuffer(bytes);
                var document = new PDFParser(input).parse(false)) {
            return !document.isEncrypted() && document.getNumberOfPages() > 0;
        } catch (IOException | RuntimeException malformed) {
            return false;
        }
    }

    private boolean isDocx(byte[] bytes) throws IOException {
        if (bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K' || bytes[2] != 3 || bytes[3] != 4) {
            return false;
        }
        var temp = Files.createTempFile("nakshatra-docx-", ".zip");
        try {
            Files.write(temp, bytes);
            try (var zip = new ZipFile(temp.toFile())) {
                return validPackage(zip);
            } catch (IOException | SAXException malformed) {
                return false;
            } catch (ParserConfigurationException unavailable) {
                throw new IOException("XML validation unavailable", unavailable);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private boolean validPackage(ZipFile zip) throws IOException, ParserConfigurationException, SAXException {
        if (zip.size() > 512) return false;
        var parser = DocumentBuilderFactory.newInstance();
        parser.setNamespaceAware(true);
        parser.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        parser.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        parser.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var builder = parser.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler());
        var names = new HashSet<String>();
        boolean types = false;
        boolean document = false;
        boolean relationships = false;
        int remaining = MAX_EXPANDED;
        var entries = zip.entries();
        while (entries.hasMoreElements()) {
            var entry = entries.nextElement();
            String name = entry.getName();
            String lower = name.toLowerCase(Locale.ROOT);
            if (!names.add(name) || name.startsWith("/") || name.contains("\\")
                    || name.contains("../") || lower.contains("vbaproject")
                    || lower.startsWith("word/embeddings/") || lower.startsWith("word/activex/")
                    || entry.getSize() > remaining) return false;
            try (var input = zip.getInputStream(entry)) {
                byte[] content = input.readNBytes(remaining + 1);
                var crc = new CRC32();
                crc.update(content);
                remaining -= content.length;
                if (remaining < 0 || content.length != entry.getSize() || crc.getValue() != entry.getCrc()) return false;

                if (name.equals("word/document.xml")) {
                    var root = builder.parse(new java.io.ByteArrayInputStream(content)).getDocumentElement();
                    document = WORD_NS.equals(root.getNamespaceURI()) && "document".equals(root.getLocalName())
                            && root.getElementsByTagNameNS(WORD_NS, "body").getLength() == 1;
                } else if (name.equals("[Content_Types].xml")) {
                    types = hasDeclaration(builder, content,
                            "http://schemas.openxmlformats.org/package/2006/content-types", "Types", "Override",
                            "PartName", "/word/document.xml", "ContentType", MAIN_TYPE);
                } else if (name.equals("_rels/.rels")) {
                    relationships = hasDeclaration(builder, content,
                            "http://schemas.openxmlformats.org/package/2006/relationships", "Relationships",
                            "Relationship", "Type",
                            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument",
                            "Target", "word/document.xml", "/word/document.xml");
                }
            }
        }
        return types && document && relationships;
    }

    private boolean hasDeclaration(javax.xml.parsers.DocumentBuilder parser, byte[] content, String namespace,
            String rootName, String elementName, String attribute, String expected, String secondAttribute,
            String... secondValues) throws IOException, SAXException {
        var root = parser.parse(new java.io.ByteArrayInputStream(content)).getDocumentElement();
        if (!namespace.equals(root.getNamespaceURI()) || !rootName.equals(root.getLocalName())) return false;
        var declarations = root.getElementsByTagNameNS(namespace, elementName);
        for (int i = 0; i < declarations.getLength(); i++) {
            var element = (org.w3c.dom.Element) declarations.item(i);
            if (expected.equals(element.getAttribute(attribute))
                    && Arrays.asList(secondValues).contains(element.getAttribute(secondAttribute))
                    && !"External".equalsIgnoreCase(element.getAttribute("TargetMode"))) return true;
        }
        return false;
    }

    private InvalidRequestException invalid(String message) {
        return new InvalidRequestException(message);
    }
}
