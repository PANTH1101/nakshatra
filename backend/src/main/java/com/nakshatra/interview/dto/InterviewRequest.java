package com.nakshatra.interview.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.interview.entity.InterviewEvent.Kind;
import com.nakshatra.interview.entity.InterviewMode;
import com.nakshatra.interview.entity.InterviewSlot;
import com.nakshatra.interview.service.InterviewService.Offer;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Local strict reader: preserve the supplied offset, numeric types and exact set of keys. */
@Component
public class InterviewRequest {
    private final ObjectReader reader;

    public InterviewRequest(ObjectMapper mapper) {
        reader = mapper.readerFor(JsonNode.class).with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    public record Invitation(long expectedApplicationRevision, Offer offer) {}

    public record Decision(long expectedRevision, Kind kind, Offer replacement,
                           OffsetDateTime proposedStart, String proposedZone) {}

    public enum Command { RESPONSE, REQUEST, REPLACE, KEEP, CANCEL, OUTCOME }

    public Invitation invitation(byte[] body) {
        var fields = parse(body);
        return new Invitation(revision(fields,"expectedApplicationRevision"), offer(fields,"expectedApplicationRevision"));
    }

    public Decision decision(Command command, byte[] body) {
        var fields = parse(body);
        long revision = revision(fields,"expectedRevision");
        if (command == Command.REPLACE) {
            return new Decision(revision,Kind.RESCHEDULED,offer(fields,"expectedRevision"),null,null);
        }
        if (command == Command.REQUEST) {
            keys(fields,Set.of("expectedRevision","proposedStart","proposedZone"));
            return new Decision(revision,Kind.RESCHEDULE_REQUESTED,null,date(fields,"proposedStart"),text(fields,"proposedZone"));
        }
        Kind kind = switch (command) {
            case RESPONSE -> choice(fields,"response",Kind.ACCEPTED,Kind.DECLINED);
            case OUTCOME -> choice(fields,"outcome",Kind.COMPLETED,Kind.NO_SHOW);
            case KEEP -> Kind.RESCHEDULE_DECLINED;
            case CANCEL -> Kind.CANCELLED;
            default -> throw invalid();
        };
        if (command == Command.KEEP || command == Command.CANCEL) keys(fields,Set.of("expectedRevision"));
        return new Decision(revision,kind,null,null,null);
    }

    private JsonNode parse(byte[] body) {
        if (body.length > 16384) throw invalid();
        try {
            JsonNode value = reader.readValue(body);
            if (value == null || !value.isObject()) throw invalid();
            return value;
        } catch (IOException malformed) {
            throw invalid();
        }
    }

    private static Offer offer(JsonNode fields, String version) {
        InterviewMode mode;
        try {
            mode = InterviewMode.valueOf(text(fields,"mode"));
        } catch (IllegalArgumentException unsupported) {
            throw invalid();
        }
        String detail = switch (mode) {
            case ONLINE -> "meetingUrl";
            case PHONE -> "phoneInstructions";
            case IN_PERSON -> "venue";
        };
        keys(fields,Set.of(version,"roundLabel","start","zoneId","durationMinutes","mode",detail));
        var duration = fields.path("durationMinutes");
        if (!duration.isIntegralNumber() || !duration.canConvertToInt()) throw invalid();
        var slot = InterviewSlot.of(date(fields,"start"),text(fields,"zoneId"),duration.intValue());
        return new Offer(slot,mode,fields.hasNonNull("roundLabel") ? text(fields,"roundLabel") : null,text(fields,detail));
    }

    private static void keys(JsonNode node, Set<String> allowed) {
        node.fieldNames().forEachRemaining(key -> {
            if (!allowed.contains(key)) throw invalid();
        });
    }

    private static Kind choice(JsonNode fields, String key, Kind first, Kind second) {
        keys(fields,Set.of("expectedRevision",key));
        String value = text(fields,key);
        if (value.equals(first.name())) return first;
        if (value.equals(second.name())) return second;
        throw invalid();
    }

    private static long revision(JsonNode fields, String name) {
        var value = fields.path(name);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue()<0) throw invalid();
        return value.longValue();
    }

    private static OffsetDateTime date(JsonNode fields, String key) {
        String value = text(fields,key);
        if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}(:00)?(Z|[+-][0-9]{2}:[0-9]{2})")) throw invalid();
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException malformed) {
            throw invalid();
        }
    }

    private static String text(JsonNode fields, String name) {
        var value = fields.path(name);
        if (!value.isTextual() || value.textValue().isBlank()) throw invalid();
        return value.textValue();
    }

    private static InvalidRequestException invalid() {
        return new InvalidRequestException("Invalid interview request");
    }
}
