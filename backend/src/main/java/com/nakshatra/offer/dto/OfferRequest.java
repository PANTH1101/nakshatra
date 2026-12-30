package com.nakshatra.offer.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.job.entity.EmploymentType;
import com.nakshatra.job.entity.SalaryPeriod;
import com.nakshatra.offer.entity.OfferTerms;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class OfferRequest {
    private final ObjectReader reader;

    public OfferRequest(ObjectMapper mapper) {
        reader = mapper.readerFor(JsonNode.class).with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    }

    public record Issue(long expectedApplicationRevision, OfferTerms terms, Instant deadline) {}
    public record Revision(long expectedRevision, long expectedApplicationRevision) {}
    public record Replacement(Revision revision, OfferTerms terms, Instant deadline) {}

    public Issue issue(byte[] body) {
        var root = object(body, Set.of("expectedApplicationRevision","terms","deadline"));
        return new Issue(revision(root,"expectedApplicationRevision"), terms(root.get("terms")), deadline(root));
    }

    public Revision decision(byte[] body) {
        return revisions(object(body,Set.of("expectedRevision","expectedApplicationRevision")));
    }

    public Replacement replacement(byte[] body) {
        var root = object(body,Set.of("expectedRevision","expectedApplicationRevision","terms","deadline"));
        return new Replacement(revisions(root),terms(root.get("terms")),deadline(root));
    }

    private Revision revisions(JsonNode root) {
        return new Revision(revision(root,"expectedRevision"),revision(root,"expectedApplicationRevision"));
    }

    private JsonNode object(byte[] body, Set<String> keys) {
        if (body.length > 16384) throw invalid();
        try {
            return checked(reader.readValue(body), keys);
        } catch (IOException malformed) {
            throw invalid();
        }
    }

    private static JsonNode checked(JsonNode value, Set<String> keys) {
        if (value == null || !value.isObject()) throw invalid();
        value.fieldNames().forEachRemaining(key -> { if (!keys.contains(key)) throw invalid(); });
        return value;
    }

    private static OfferTerms terms(JsonNode node) {
        var data = checked(node,Set.of("amount","currency","salaryPeriod","employmentType","joiningDate",
                "location","benefits","additionalTerms"));
        try {
            var value = data.path("amount");
            // A decimal string avoids rounding when terms are edited in JavaScript.
            BigDecimal amount = value.isNumber() ? value.decimalValue() : new BigDecimal(text(value));
            var benefits = new ArrayList<String>();
            if (data.hasNonNull("benefits")) {
                if (!data.get("benefits").isArray() || data.get("benefits").size() > 12) throw invalid();
                data.get("benefits").forEach(item -> benefits.add(text(item)));
            }
            return new OfferTerms(amount,text(data.path("currency")),SalaryPeriod.valueOf(text(data.path("salaryPeriod"))),
                    EmploymentType.valueOf(text(data.path("employmentType"))),LocalDate.parse(text(data.path("joiningDate"))),
                    text(data.path("location")),benefits,
                    data.hasNonNull("additionalTerms") ? text(data.get("additionalTerms")) : null);
        } catch (IllegalArgumentException | DateTimeParseException malformed) {
            throw invalid();
        }
    }

    private static Instant deadline(JsonNode root) {
        if (!root.hasNonNull("deadline")) return null;
        try {
            return OffsetDateTime.parse(text(root.get("deadline"))).toInstant();
        } catch (DateTimeParseException malformed) {
            throw invalid();
        }
    }

    private static long revision(JsonNode node, String key) {
        var value = node.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) throw invalid();
        return value.longValue();
    }

    private static String text(JsonNode value) {
        if (!value.isTextual()) throw invalid();
        return value.textValue();
    }

    private static InvalidRequestException invalid() {
        return new InvalidRequestException("Invalid offer request");
    }
}
