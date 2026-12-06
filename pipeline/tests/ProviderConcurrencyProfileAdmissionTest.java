package com.pinpop.providerconcurrency.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ProviderConcurrencyProfileAdmissionTest {

    @Test
    void productDefaultStaysEightActiveEightWaiting() {
        var profile = ProviderConcurrencyProfile.forMode(ProviderConcurrencyMode.PROVIDER_SCOPED);
        assertThat(profile.admissionCapacity()).isEqualTo(8);
        assertThat(profile.admissionWaiterBound()).isEqualTo(8);
        assertThat(profile.providerWaiterBound()).isEqualTo(8);
    }

    @Test
    void raisedAdmissionAlsoRaisesWaitingRoomSoAdmittedRequestsAreNotRejected() {
        var profile = ProviderConcurrencyProfile.forMode(ProviderConcurrencyMode.PROVIDER_SCOPED).withAdmissionCapacity(16);
        assertThat(profile.admissionCapacity()).isEqualTo(16);
        assertThat(profile.admissionWaiterBound()).isEqualTo(16);
        assertThat(profile.providerWaiterBound()).isEqualTo(16);
        assertThat(profile.geminiCapacity()).isEqualTo(2);
    }

    @Test
    void loweredAdmissionKeepsProviderWaitingRoomAndRejectsOutOfRangeValues() {
        var profile = ProviderConcurrencyProfile.forMode(ProviderConcurrencyMode.PROVIDER_SCOPED).withAdmissionCapacity(4);
        assertThat(profile.admissionCapacity()).isEqualTo(4);
        assertThat(profile.providerWaiterBound()).isEqualTo(8);
        assertThatThrownBy(() -> profile.withAdmissionCapacity(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> profile.withAdmissionCapacity(65)).isInstanceOf(IllegalArgumentException.class);
    }
}
