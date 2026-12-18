package com.nakshatra.auth.entity;

/**
 * Distinguishes public OAuth2 login/registration flows from authenticated account-linking flows.
 */
public enum OAuthFlowType {
    LOGIN,
    LINK
}
