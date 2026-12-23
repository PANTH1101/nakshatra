package com.nakshatra.resume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.resume.service.ResumeUploadValidator;
import com.nakshatra.resume.storage.LocalResumeStorage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;

class ResumeValidationTest {
    private final ResumeUploadValidator validator = new ResumeUploadValidator(DataSize.ofKilobytes(8));

    @Test
    void acceptsPdfAndDocx() throws IOException {
        assertThat(validate("cv.pdf", "application/pdf", ResumeDocuments.pdf()).filename()).isEqualTo("cv.pdf");
        assertThat(validate("cv.docx", ResumeDocuments.DOCX, ResumeDocuments.docx()).contentType())
                .isEqualTo(ResumeDocuments.DOCX);
    }

    @Test
    void rejectsEmptyOversizedUnsupportedMimeMismatchAndMalformed() throws IOException {
        byte[] pdf = ResumeDocuments.pdf();
        rejects("cv.pdf", "application/pdf", new byte[0]);
        rejects("cv.pdf", "application/pdf", new byte[8193]);
        rejects("cv.exe", "application/pdf", pdf);
        rejects("cv.pdf", ResumeDocuments.DOCX, pdf);
        rejects("cv.docx", ResumeDocuments.DOCX, pdf);
        rejects("cv.pdf", "application/pdf", "%PDF-1.5\ninvalid\n%%EOF".getBytes(StandardCharsets.US_ASCII));
        rejects("cv.docx", ResumeDocuments.DOCX, ResumeDocuments.zip(Map.of("test.txt", "Generic archive")));
        byte[] docx = ResumeDocuments.docx();
        rejects("cv.docx", ResumeDocuments.DOCX, Arrays.copyOf(docx, docx.length - 10));
        rejects("../cv.pdf", "application/pdf", pdf);
        rejects("..\\cv.pdf", "application/pdf", pdf);
    }

    @Test
    void localStorageRejectsNonOpaqueKeysAndNeverFollowsObjectSymlinks(@TempDir Path temp) throws IOException {
        var storage = new LocalResumeStorage(temp.resolve("private"));
        var outside = Files.writeString(temp.resolve("outside"), "secret");
        assertThatThrownBy(() -> storage.open("../outside")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.delete(outside.toString())).isInstanceOf(IllegalArgumentException.class);
        String key = UUID.randomUUID().toString();
        Files.createSymbolicLink(temp.resolve("private").resolve(key), outside);
        assertThat(storage.exists(key)).isFalse();
        assertThatThrownBy(() -> storage.store(key, new byte[]{1}, "application/pdf")).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> storage.open(key)).isInstanceOf(IOException.class);
        storage.delete(key);
        assertThat(Files.readString(outside)).isEqualTo("secret");
    }

    private ResumeUploadValidator.Upload validate(String filename, String type, byte[] content) throws IOException {
        return validator.validate(new MockMultipartFile("file", filename, type, content));
    }

    private void rejects(String filename, String type, byte[] content) {
        assertThatThrownBy(() -> validate(filename, type, content)).isInstanceOf(InvalidRequestException.class);
    }
}
