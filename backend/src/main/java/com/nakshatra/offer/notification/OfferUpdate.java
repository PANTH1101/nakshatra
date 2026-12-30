package com.nakshatra.offer.notification;

import com.nakshatra.offer.entity.OfferStatus;
import java.util.UUID;

public record OfferUpdate(UUID id, long revision, OfferStatus status, boolean sendToRecruiter) {}
