package com.nakshatra.applicant.entity;

import com.nakshatra.applicant.validation.WebUrl;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Embeddable
public record Project(
        @NotBlank @Size(max = 200) @Column(length = 200) String name,
        @Size(max = 2000) @Column(length = 2000) String description,
        @WebUrl @Column(length = 2048) String url) {
}
