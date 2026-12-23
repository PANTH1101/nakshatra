package com.nakshatra.resume.parsing.extraction;

import static com.nakshatra.resume.parsing.extraction.ResumeTextExtractionException.Reason.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.*;

import com.nakshatra.resume.dto.ResumeMetadata.Version;
import com.nakshatra.resume.service.ResumeService;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TikaResumeTextExtractorTest {
    private final TikaResumeTextExtractor extractor = new TikaResumeTextExtractor(mock(ResumeService.class));

    @Test
    void extractsPdfTextAndCountsPhysicalPages() throws IOException {
        var result = parse(pdf("Résumé & C++ <Java> 95% / (team)", 2), TikaResumeTextExtractor.PDF);
        assertThat(result.text()).isEqualTo("Résumé & C++ <Java> 95% / (team)");
        assertThat(result.pageCount()).isEqualTo(2);
        assertThat(result.characterCount()).isEqualTo(result.text().length());
        assertThat(result.toString()).doesNotContain("Résumé");
    }

    @Test
    void extractsDocxUnicodeAndLiteralSpecialCharactersWithoutGuessingPages() throws IOException {
        String text = "Résumé — 東京 — नमस्ते — 🧑 & <Java> C++ | 95%";
        var result = parse(docx(text), TikaResumeTextExtractor.DOCX);
        assertThat(result.text()).isEqualTo(text);
        assertThat(result.pageCount()).isNull();
        assertThat(result.characterCount()).isEqualTo(text.codePointCount(0, text.length()));
    }

    @Test
    void rejectsBlankPdfAndDocx() throws IOException {
        rejects(pdf(null, 1), TikaResumeTextExtractor.PDF, NO_TEXT);
        rejects(docx(null), TikaResumeTextExtractor.DOCX, NO_TEXT);
        rejects(docx("  \u00A0  "), TikaResumeTextExtractor.DOCX, NO_TEXT);
        rejects(new byte[0], TikaResumeTextExtractor.PDF, NO_TEXT);
    }

    @Test
    void rejectsImageOnlyPdfWithoutUsingOcr() throws IOException {
        byte[] bytes;
        try (var document = new PDDocument()) {
            var page = new PDPage();
            document.addPage(page);
            var image = LosslessFactory.createFromImage(document, new BufferedImage(30, 10, BufferedImage.TYPE_INT_RGB));
            try (var content = new PDPageContentStream(document, page)) {
                content.drawImage(image, 20, 20);
            }
            bytes = save(document);
        }
        rejects(bytes, TikaResumeTextExtractor.PDF, NO_TEXT);
    }

    @Test
    void rejectsMalformedPdfAndDocxWithSafeErrors() throws IOException {
        rejects("%PDF-1.7\nprivate-field\n%%EOF".getBytes(StandardCharsets.UTF_8),
                TikaResumeTextExtractor.PDF, UNREADABLE_DOCUMENT);
        rejects(new byte[]{'P', 'K', 3, 4, 0}, TikaResumeTextExtractor.DOCX, UNREADABLE_DOCUMENT);
        byte[] valid = docx("Valid document");
        rejects(Arrays.copyOf(valid, valid.length - 10), TikaResumeTextExtractor.DOCX, UNREADABLE_DOCUMENT);
        byte[] badXml = replaceWordDocument(valid, "<broken>private-field");
        rejects(badXml, TikaResumeTextExtractor.DOCX, UNREADABLE_DOCUMENT);
    }

    @Test
    void treatsExternalHyperlinksAsTextAndRejectsExternalDtds() throws IOException {
        var requests = new AtomicInteger();
        var endpoint = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        endpoint.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        endpoint.start();
        try (var document = new XWPFDocument()) {
            String url = "http://127.0.0.1:" + endpoint.getAddress().getPort();
            var link = document.createParagraph().createHyperlinkRun(url);
            link.setText("Applicant portfolio");
            var buffer = new ByteArrayOutputStream();
            document.write(buffer);
            assertThat(parse(buffer.toByteArray(), TikaResumeTextExtractor.DOCX).text()).contains("Applicant portfolio");
            var externalDtd = replaceWordDocument(buffer.toByteArray(), """
                    <!DOCTYPE w:document SYSTEM "%s">
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                      <w:body><w:p><w:r><w:t>Resume</w:t></w:r></w:p></w:body>
                    </w:document>
                    """.formatted(url));
            rejects(externalDtd, TikaResumeTextExtractor.DOCX, UNREADABLE_DOCUMENT);
            assertThat(requests.get()).isZero();
        } finally {
            endpoint.stop(0);
        }
    }

    @Test
    void rejectsUnsupportedTypeAndPlainZip() throws IOException {
        rejects(new byte[]{1}, "text/plain", UNSUPPORTED_FORMAT);
        rejects(zip("document.txt", new byte[]{1}), TikaResumeTextExtractor.DOCX, UNREADABLE_DOCUMENT);
    }

    @Test
    void enforcesFileTextPageAndArchiveLimits() throws IOException {
        rejects(new byte[TikaResumeTextExtractor.MAX_FILE_BYTES + 1], TikaResumeTextExtractor.PDF, LIMIT_EXCEEDED);
        rejects(pdf(null, TikaResumeTextExtractor.MAX_PDF_PAGES + 1), TikaResumeTextExtractor.PDF, LIMIT_EXCEEDED);
        var text = new StringBuilder();
        while (text.length() <= TikaResumeTextExtractor.MAX_TEXT_UNITS + 1_000) text.append(UUID.randomUUID()).append(' ');
        rejects(docx(text.toString()), TikaResumeTextExtractor.DOCX, LIMIT_EXCEEDED);
        rejects(zip("expanded", new byte[25 * 1024 * 1024 + 1]), TikaResumeTextExtractor.DOCX, LIMIT_EXCEEDED);
    }

    @Test
    void reusesVerifiedDownloadAndClosesFileOnSuccessAndFailure(@TempDir Path temporary) throws IOException {
        var resumes = mock(ResumeService.class);
        var service = new TikaResumeTextExtractor(resumes);
        UUID owner = UUID.randomUUID();
        UUID resume = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        var path = temporary.resolve("verified");
        byte[] pdf = pdf("Verified text", 1);
        Files.write(path, pdf);
        try (var verified = FileChannel.open(path)) {
            var metadata = new Version(version, 2, "resume.pdf", TikaResumeTextExtractor.PDF, pdf.length, "", Instant.now());
            when(resumes.download(owner, resume, version)).thenReturn(new ResumeService.Download(metadata, verified));
            assertThat(service.extract(owner, resume, version).text()).isEqualTo("Verified text");
            assertThat(verified.isOpen()).isFalse();
        }
        Files.writeString(path, "malformed");
        try (var verified = FileChannel.open(path)) {
            var metadata = new Version(version, 2, "resume.pdf", TikaResumeTextExtractor.PDF, 9, "", Instant.now());
            when(resumes.download(owner, resume, version)).thenReturn(new ResumeService.Download(metadata, verified));
            assertThatExceptionOfType(ResumeTextExtractionException.class)
                    .isThrownBy(() -> service.extract(owner, resume, version));
            assertThat(verified.isOpen()).isFalse();
        }
        verify(resumes, times(2)).download(owner, resume, version);
    }

    private ResumeTextExtractionResult parse(byte[] bytes, String type) {
        return extractor.extract(new ByteArrayInputStream(bytes), type);
    }

    private void rejects(byte[] bytes, String type, ResumeTextExtractionException.Reason reason) {
        assertThatExceptionOfType(ResumeTextExtractionException.class).isThrownBy(() -> parse(bytes, type))
                .satisfies(error -> {
                    assertThat(error.reason()).isEqualTo(reason);
                    assertThat(error.getMessage()).doesNotContain("private-field");
                    assertThat(error.getCause()).isNull();
                });
    }

    private static byte[] pdf(String text, int pageCount) throws IOException {
        try (var document = new PDDocument()) {
            for (int index = 0; index < pageCount; index++) {
                var page = new PDPage();
                document.addPage(page);
                if (index == 0 && text != null) {
                    try (var content = new PDPageContentStream(document, page)) {
                        content.beginText();
                        content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                        content.newLineAtOffset(30, 600);
                        content.showText(text);
                        content.endText();
                    }
                }
            }
            return save(document);
        }
    }

    private static byte[] save(PDDocument document) throws IOException {
        var buffer = new ByteArrayOutputStream();
        document.save(buffer);
        return buffer.toByteArray();
    }

    private static byte[] docx(String text) throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var document = new XWPFDocument()) {
            var paragraph = document.createParagraph();
            if (text != null) paragraph.createRun().setText(text);
            document.write(buffer);
        }
        return buffer.toByteArray();
    }

    private static byte[] zip(String name, byte[] content) throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var archive = new ZipOutputStream(buffer)) {
            archive.putNextEntry(new ZipEntry(name));
            archive.write(content);
            archive.closeEntry();
        }
        return buffer.toByteArray();
    }

    private static byte[] replaceWordDocument(byte[] docx, String xml) throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var source = new ZipInputStream(new ByteArrayInputStream(docx));
                var result = new ZipOutputStream(buffer)) {
            for (var entry = source.getNextEntry(); entry != null; entry = source.getNextEntry()) {
                result.putNextEntry(new ZipEntry(entry.getName()));
                if ("word/document.xml".equals(entry.getName())) result.write(xml.getBytes(StandardCharsets.UTF_8));
                else source.transferTo(result);
                result.closeEntry();
            }
        }
        return buffer.toByteArray();
    }
}
