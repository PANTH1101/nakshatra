package com.nakshatra.job.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

/** Strict numeric and deadline inputs for the job routes without changing global JSON coercion. */
public final class JobJson {
    private JobJson() {}

    public static class Text extends JsonDeserializer<String> {
        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (parser.hasToken(JsonToken.VALUE_STRING)) return parser.getText();
            return context.reportInputMismatch(String.class, "Expected a JSON string");
        }
    }

    public static class IntegerValue extends JsonDeserializer<Integer> {
        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (parser.hasToken(JsonToken.VALUE_NUMBER_INT)) return parser.getIntValue();
            return context.reportInputMismatch(Integer.class, "Expected a JSON integer");
        }
    }

    public static class RevisionValue extends JsonDeserializer<Long> {
        @Override
        public Long getNullValue(DeserializationContext context) throws JsonMappingException {
            return context.reportInputMismatch(Long.class, "Expected a non-null JSON revision");
        }

        @Override
        public Long getAbsentValue(DeserializationContext context) {
            return null;
        }

        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (parser.hasToken(JsonToken.VALUE_NUMBER_INT)) return parser.getLongValue();
            return context.reportInputMismatch(Long.class, "Expected a JSON integer");
        }
    }

    public static class DecimalValue extends JsonDeserializer<BigDecimal> {
        @Override
        public BigDecimal deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (parser.currentToken().isNumeric()) return parser.getDecimalValue();
            return context.reportInputMismatch(BigDecimal.class, "Expected a JSON number");
        }
    }

    public static class Deadline extends JsonDeserializer<OffsetDateTime> {
        // PostgreSQL's finite timestamp range expressed on the proleptic Gregorian calendar.
        private static final Instant FIRST = Instant.parse("-004713-11-24T00:00:00Z");
        private static final Instant END = Instant.parse("+294277-01-01T00:00:00Z");

        @Override
        public OffsetDateTime deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (parser.hasToken(JsonToken.VALUE_STRING)) {
                try {
                    var time = OffsetDateTime.parse(parser.getText());
                    // PostgreSQL timestamps store microseconds. Compare exactly what will be persisted.
                    var instant = time.toInstant();
                    if (time.getNano() % 1000 == 0 && !instant.isBefore(FIRST) && instant.isBefore(END)) {
                        return time;
                    }
                } catch (DateTimeParseException ignored) {
                    // Use the same safe error for all malformed deadlines.
                }
            }
            return context.reportInputMismatch(OffsetDateTime.class,
                    "Expected an ISO 8601 timestamp with an offset and at most six fractional digits");
        }
    }
}
