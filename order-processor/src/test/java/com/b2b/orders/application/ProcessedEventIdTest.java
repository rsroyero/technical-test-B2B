package com.b2b.orders.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProcessedEventIdTest {

    @Test
    void matchesTheReferenceVersion5Uuid() {
        UUID dnsNamespace = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");

        assertThat(ProcessedEventId.nameBased(dnsNamespace, "www.example.com"))
                .hasToString("2ed6657d-e927-568b-95e1-2665a8aea6a2");
    }

    @Test
    void isDerivedFromTheSourceEventAsTheContractDescribes() {
        assertThat(ProcessedEventId.NAMESPACE).hasToString("35f93739-808d-5585-a568-ef3a706b5cdc");
        assertThat(ProcessedEventId.from("01J8ZP6M5E4RH0K7Y2N9A3TQWX"))
                .isEqualTo("0381b8fa-7cc9-5124-a3d9-eed783e48d7c")
                .isEqualTo(ProcessedEventId.from("01J8ZP6M5E4RH0K7Y2N9A3TQWX"));
    }
}
