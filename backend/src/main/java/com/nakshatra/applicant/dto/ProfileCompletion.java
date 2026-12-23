package com.nakshatra.applicant.dto;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.util.StringUtils;

public record ProfileCompletion(int percentage, List<String> missing) {
    public static ProfileCompletion from(ProfileData data) {
        var missing = new ArrayList<String>();
        if (!StringUtils.hasText(data.fullName())) missing.add("fullName");
        if (Stream.of(data.location(), data.city(), data.state(), data.country()).noneMatch(StringUtils::hasText)) {
            missing.add("location");
        }
        if (data.skills().isEmpty()) missing.add("skills");
        return new ProfileCompletion(Math.round(100f * (3 - missing.size()) / 3), List.copyOf(missing));
    }
}
