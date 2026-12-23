package com.nakshatra.resume.parsing.extraction;

import static com.nakshatra.resume.parsing.extraction.ResumeTextExtractionException.Reason.*;

import static com.nakshatra.resume.parsing.ResumeParsingTiming.Stage.DOWNLOAD_TRANSACTION;
import static com.nakshatra.resume.parsing.ResumeParsingTiming.Stage.TIKA_EXTRACTION;
import static com.nakshatra.resume.parsing.ResumeParsingTiming.measure;

import com.nakshatra.resume.service.ResumeService;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.zip.CRC32;
import java.util.zip.ZipFile;
import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.io.RandomAccessStreamCache.StreamCacheCreateFunction;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.tika.exception.TikaException;
import org.apache.tika.exception.WriteLimitReachedException;
import org.apache.tika.extractor.EmbeddedDocumentExtractor;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.PagedText;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.microsoft.OfficeParserConfig;
import org.apache.tika.parser.microsoft.ooxml.OOXMLParser;
import org.apache.tika.parser.pdf.PDFParser;
import org.apache.tika.parser.pdf.PDFParserConfig;
import org.apache.tika.sax.BodyContentHandler;
import org.springframework.stereotype.Service;
import org.xml.sax.ContentHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

@Service
@ResumeStorageEnabled
public class TikaResumeTextExtractor implements ResumeTextExtractor {
    static final String PDF = "application/pdf";
    static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    static final int MAX_FILE_BYTES = 5 * 1024 * 1024;
    static final int MAX_TEXT_UNITS = 100_000;
    static final int MAX_PDF_PAGES = 50;
    private static final int MAX_DOCX_ENTRIES = 512;
    private static final int MAX_DOCX_EXPANDED_BYTES = 25 * 1024 * 1024;
    private static final Set<String> DOCX_PARTS = Set.of("[Content_Types].xml", "_rels/.rels", "word/document.xml");

    private final ResumeService resumes;
    private final Semaphore slots = new Semaphore(2);

    public TikaResumeTextExtractor(ResumeService resumes) {
        this.resumes = resumes;
    }

    @Override
    public ResumeTextExtractionResult extract(UUID owner, UUID resumeId, UUID versionId) {
        if (!slots.tryAcquire()) throw new ResumeTextExtractionException(BUSY);
        try {
            // The transactional download has finished verifying bytes and released its lock on return.
            try (var verified = measure(DOWNLOAD_TRANSACTION, () -> resumes.download(owner, resumeId, versionId))) {
                if (verified.metadata().sizeBytes() > MAX_FILE_BYTES) {
                    throw new ResumeTextExtractionException(LIMIT_EXCEEDED);
                }
                return measure(TIKA_EXTRACTION,
                        () -> extract(Channels.newInputStream(verified.content()), verified.metadata().contentType()));
            } catch (IOException failure) {
                throw new ResumeTextExtractionException(UNREADABLE_DOCUMENT);
            }
        } finally {
            slots.release();
        }
    }

    ResumeTextExtractionResult extract(InputStream input, String contentType) {
        if (!PDF.equals(contentType) && !DOCX.equals(contentType)) {
            throw new ResumeTextExtractionException(UNSUPPORTED_FORMAT);
        }
        var context = new ParseContext();
        context.set(EmbeddedDocumentExtractor.class, new EmbeddedDocumentExtractor() {
            @Override
            public boolean shouldParseEmbedded(Metadata metadata) {
                return false;
            }

            @Override
            public void parseEmbedded(InputStream source, ContentHandler handler, Metadata metadata, boolean outputHtml) {
                // Embedded content is outside the extraction scope.
            }
        });

        var metadata = new Metadata();
        var handler = new BodyContentHandler(MAX_TEXT_UNITS);
        try {
            byte[] bytes = input.readNBytes(MAX_FILE_BYTES + 1);
            if (bytes.length > MAX_FILE_BYTES) throw new ResumeTextExtractionException(LIMIT_EXCEEDED);
            if (bytes.length == 0) throw new ResumeTextExtractionException(NO_TEXT);

            if (PDF.equals(contentType)) {
                extractPdf(bytes, context, metadata, handler);
            } else {
                extractDocx(bytes, context, metadata, handler);
            }
        } catch (ResumeTextExtractionException failure) {
            throw failure;
        } catch (IOException | SAXException | TikaException | RuntimeException failure) {
            if (WriteLimitReachedException.isWriteLimitReached(failure)) {
                throw new ResumeTextExtractionException(LIMIT_EXCEEDED);
            }
            throw new ResumeTextExtractionException(UNREADABLE_DOCUMENT);
        }

        String text = handler.toString().strip();
        if (text.codePoints().noneMatch(codePoint -> !Character.isWhitespace(codePoint)
                && !Character.isSpaceChar(codePoint) && !Character.isISOControl(codePoint)
                && Character.getType(codePoint) != Character.FORMAT)) {
            throw new ResumeTextExtractionException(NO_TEXT);
        }
        // DOCX pagination depends on layout and its saved page count can be stale.
        Integer pages = PDF.equals(contentType) ? metadata.getInt(PagedText.N_PAGES) : null;
        return new ResumeTextExtractionResult(text, pages, text.codePointCount(0, text.length()));
    }

    private void extractPdf(byte[] bytes, ParseContext context, Metadata metadata, ContentHandler handler)
            throws IOException, TikaException, SAXException {
        if (bytes.length < 5 || !new String(bytes, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-")) {
            throw new ResumeTextExtractionException(UNREADABLE_DOCUMENT);
        }
        var config = new PDFParserConfig();
        config.setOcrStrategy(PDFParserConfig.OCR_STRATEGY.NO_OCR);
        config.setExtractInlineImages(false);
        config.setExtractActions(false);
        config.setExtractAnnotationText(false);
        config.setExtractBookmarksText(false);
        config.setExtractAcroFormContent(false);
        config.setIfXFAExtractOnlyXFA(false);
        config.setParseIncrementalUpdates(false);
        config.setCatchIntermediateIOExceptions(false);
        config.setMaxMainMemoryBytes(MAX_FILE_BYTES);
        context.set(PDFParserConfig.class, config);
        new StrictPdfParser().parse(new ByteArrayInputStream(bytes), handler, metadata, context);
    }

    /** Apply the page limit while opening the PDF, before Tika processes page content. */
    private static final class StrictPdfParser extends PDFParser {
        @Override
        protected PDDocument getPDDocument(InputStream source, TikaInputStream tikaSource, String password,
                StreamCacheCreateFunction cache, Metadata metadata, ParseContext context) throws IOException {
            var input = new RandomAccessReadBuffer(source);
            PDDocument document = null;
            try {
                document = new org.apache.pdfbox.pdfparser.PDFParser(input, password, null, null, cache).parse(false);
                if (document.isEncrypted()) throw new ResumeTextExtractionException(UNREADABLE_DOCUMENT);
                if (document.getNumberOfPages() > MAX_PDF_PAGES) {
                    throw new ResumeTextExtractionException(LIMIT_EXCEEDED);
                }
                return document;
            } catch (IOException | RuntimeException failure) {
                try {
                    if (document == null) input.close();
                    else document.close();
                } catch (IOException cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }
    }

    private void extractDocx(byte[] bytes, ParseContext context, Metadata metadata, ContentHandler handler)
            throws IOException, SAXException, TikaException {
        var path = Files.createTempFile("nakshatra-extract-", ".docx");
        try {
            Files.write(path, bytes);
            try (var archive = new ZipFile(path.toFile())) {
                checkDocx(archive);
                try (var mainPart = archive.getInputStream(archive.getEntry("word/document.xml"))) {
                    checkMainDocumentXml(mainPart);
                }
            }
            var office = new OfficeParserConfig();
            office.setUseSAXDocxExtractor(true);
            office.setExtractMacros(false);
            context.set(OfficeParserConfig.class, office);
            try (var document = TikaInputStream.get(path)) {
                new OOXMLParser().parse(document, handler, metadata, context);
            }
            if (!DOCX.equals(metadata.get(Metadata.CONTENT_TYPE))) {
                throw new ResumeTextExtractionException(UNSUPPORTED_FORMAT);
            }
        } finally {
            Files.deleteIfExists(path);
        }
    }

    // The SAX DOCX extractor can recover from malformed XML. Reject an invalid main part up front.
    private void checkMainDocumentXml(InputStream mainPart) throws IOException, SAXException {
        try {
            var factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var sax = factory.newSAXParser();
            sax.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            sax.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            sax.parse(mainPart, new DefaultHandler() {
                @Override
                public void error(SAXParseException failure) throws SAXException {
                    throw failure;
                }

                @Override
                public void fatalError(SAXParseException failure) throws SAXException {
                    throw failure;
                }
            });
        } catch (ParserConfigurationException failure) {
            throw new IOException("Secure resume XML validation is unavailable");
        }
    }

    private void checkDocx(ZipFile archive) throws IOException {
        if (archive.size() > MAX_DOCX_ENTRIES) throw new ResumeTextExtractionException(LIMIT_EXCEEDED);
        var names = new HashSet<String>();
        int expanded = 0;
        byte[] buffer = new byte[8192];
        var entries = archive.entries();
        while (entries.hasMoreElements()) {
            var entry = entries.nextElement();
            if (!names.add(entry.getName())) throw new ResumeTextExtractionException(UNREADABLE_DOCUMENT);
            if (entry.getSize() > MAX_DOCX_EXPANDED_BYTES - expanded) {
                throw new ResumeTextExtractionException(LIMIT_EXCEEDED);
            }
            var crc = new CRC32();
            int entrySize = 0;
            try (var content = archive.getInputStream(entry)) {
                for (int read; (read = content.read(buffer)) != -1; ) {
                    expanded += read;
                    entrySize += read;
                    if (expanded > MAX_DOCX_EXPANDED_BYTES) {
                        throw new ResumeTextExtractionException(LIMIT_EXCEEDED);
                    }
                    crc.update(buffer, 0, read);
                }
            }
            if (entrySize != entry.getSize() || crc.getValue() != entry.getCrc()) {
                throw new ResumeTextExtractionException(UNREADABLE_DOCUMENT);
            }
        }
        if (!names.containsAll(DOCX_PARTS)) throw new ResumeTextExtractionException(UNREADABLE_DOCUMENT);
    }
}
