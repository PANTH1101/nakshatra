package com.nakshatra.offer.entity;

import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.job.entity.EmploymentType;
import com.nakshatra.job.entity.SalaryPeriod;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;

public record OfferTerms(BigDecimal amount, String currency, SalaryPeriod salaryPeriod, EmploymentType employmentType,
                         LocalDate joiningDate, String location, List<String> benefits, String additionalTerms) {
    public OfferTerms {
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2
                || amount.compareTo(new BigDecimal("10000000000")) >= 0 || currency == null
                || !currency.matches("[A-Z]{3}") || salaryPeriod == null || employmentType == null
                || joiningDate == null || joiningDate.getYear() < 1 || joiningDate.getYear() > 9999) throw invalid();
        try {
            Currency.getInstance(currency);
        } catch (IllegalArgumentException unknownCurrency) {
            throw invalid();
        }
        location = text(location, 200, false);
        if (benefits != null && benefits.size() > 12) throw invalid();
        benefits = benefits == null ? List.of() : benefits.stream().map(value -> text(value, 200, false)).toList();
        additionalTerms = additionalTerms == null || additionalTerms.isBlank()
                ? null : text(additionalTerms, 4000, true);
    }

    private static String text(String value, int limit, boolean multiline) {
        if (value == null || value.isBlank() || value.length() > limit
                || value.codePoints().anyMatch(c -> Character.isISOControl(c)
                    && !(multiline && (c == '\n' || c == '\r' || c == '\t')))) throw invalid();
        return value.strip();
    }

    private static InvalidRequestException invalid() {
        return new InvalidRequestException("Invalid offer terms");
    }
}
