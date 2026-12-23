package com.nakshatra.applicant.controller;

import com.nakshatra.applicant.dto.ProfileCompletion;
import com.nakshatra.applicant.dto.ProfileData;
import com.nakshatra.applicant.service.ApplicantProfileService;
import com.nakshatra.common.response.ApiResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/applicant/profile")
@PreAuthorize("hasRole('APPLICANT')")
public class ApplicantProfileController {
    private final ApplicantProfileService profiles;

    public ApplicantProfileController(ApplicantProfileService profiles) {
        this.profiles = profiles;
    }

    @PostMapping
    public ApiResponse<Void> initialize(@AuthenticationPrincipal UUID owner) {
        profiles.initialize(owner);
        return ApiResponse.success("Applicant profile ready", null);
    }

    @GetMapping
    public ApiResponse<ProfileData> get(@AuthenticationPrincipal UUID owner) {
        return ApiResponse.success("Applicant profile retrieved", profiles.get(owner));
    }

    @PutMapping
    public ApiResponse<ProfileData> replace(@AuthenticationPrincipal UUID owner, @Valid @RequestBody ProfileData data) {
        return ApiResponse.success("Applicant profile updated", profiles.replace(owner, data));
    }

    @GetMapping("/completion")
    public ApiResponse<ProfileCompletion> completion(@AuthenticationPrincipal UUID owner) {
        return ApiResponse.success("Profile completion calculated", ProfileCompletion.from(profiles.get(owner)));
    }
}
