package com.nakshatra.job.dto;

import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.common.pagination.PaginationParameters;
import com.nakshatra.job.entity.EmploymentType;
import com.nakshatra.job.entity.JobStatus;
import com.nakshatra.job.entity.WorkplaceType;
import java.util.Set;
import org.springframework.util.MultiValueMap;

public final class JobQuery {
    private JobQuery() {}

    public enum Order { newest, oldest }

    public record Pagination(int page, int size) {
        public int offset() { return page * size; }

        public static Pagination from(MultiValueMap<String, String> params) {
            return new Pagination(integer(params, "page", PaginationParameters.DEFAULT_PAGE, 0, 1000),
                    integer(params, "size", PaginationParameters.DEFAULT_SIZE, 1, PaginationParameters.MAX_SIZE));
        }
    }

    public record Discovery(Pagination pagination, String keyword, EmploymentType employmentType,
                            WorkplaceType workplaceType, String location, String skill, Order order) {
        public static Discovery from(MultiValueMap<String, String> params) {
            verifyKeys(params, Set.of("q", "employmentType", "workplaceType", "location", "skill", "sort", "page", "size"));
            var order = enumValue(params, "sort", Order.class);
            String keyword = text(params, "q", 100);
            if (params.containsKey("q") && keyword == null) {
                throw new InvalidRequestException("Search must contain searchable terms");
            }
            return new Discovery(Pagination.from(params), keyword,
                    enumValue(params, "employmentType", EmploymentType.class),
                    enumValue(params, "workplaceType", WorkplaceType.class),
                    text(params, "location", 160), text(params, "skill", 80), order == null ? Order.newest : order);
        }
    }

    public record Owned(Pagination pagination, JobStatus status) {
        public static Owned from(MultiValueMap<String, String> params) {
            verifyKeys(params, Set.of("page", "size", "status"));
            return new Owned(Pagination.from(params), enumValue(params, "status", JobStatus.class));
        }
    }

    public static long deletionRevision(MultiValueMap<String, String> params) {
        verifyKeys(params, Set.of("expectedRevision"));
        String raw = params.getFirst("expectedRevision");
        if (raw != null) {
            try {
                long revision = Long.parseLong(raw);
                if (revision >= 0) return revision;
            } catch (NumberFormatException ignored) {
                // Reject malformed, out-of-range and absent revisions consistently.
            }
        }
        throw new InvalidRequestException("A nonnegative expected revision is required");
    }

    private static void verifyKeys(MultiValueMap<String, String> params, Set<String> allowed) {
        params.forEach((key, values) -> {
            if (!allowed.contains(key) || values.size() != 1) {
                throw new InvalidRequestException("Unknown or repeated job query parameter");
            }
        });
    }

    private static int integer(MultiValueMap<String, String> params, String key, int fallback, int min, int max) {
        String raw = params.getFirst(key);
        if (raw == null) return fallback;
        try {
            int number = Integer.parseInt(raw);
            if (number >= min && number <= max) return number;
        } catch (NumberFormatException ignored) {
            // Report the same error for malformed numbers and out-of-range values.
        }
        throw new InvalidRequestException("Invalid value for " + key);
    }

    private static <E extends Enum<E>> E enumValue(MultiValueMap<String, String> params, String key, Class<E> type) {
        String value = params.getFirst(key);
        if (value == null) return null;
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException failure) {
            throw new InvalidRequestException("Unsupported value for " + key);
        }
    }

    private static String text(MultiValueMap<String, String> params, String key, int max) {
        String value = JobWrite.normalize(params.getFirst(key), false);
        if (value != null && value.length() > max) throw new InvalidRequestException("Value too long for " + key);
        return value;
    }
}
