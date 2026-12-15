package com.ticketing.event.adapter.in.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/**
 * {@code POST /api/v1/events} gövdesi.
 *
 * <p>API modelleri (DTO) domain nesnelerinden ayrıdır: API sözleşmesi domain'den bağımsız değişebilmeli. Bean Validation
 * sadece BİÇİMİ denetler (boş mu, pozitif mi). "Başlangıç gelecekte olmalı" gibi İŞ kuralları domain'dedir
 * ({@code Event}), çünkü saate ve duruma bağlıdır.
 */
record CreateEventRequest(
        // Genel "boyut" mesajı yerine servisin kendi kodu (ADR-0017): mesajı errors/messages_*.properties dosyasında.
        @NotBlank @Size(max = 200, message = "{EVT-VAL-0005}")
        String name,

        @NotBlank @Size(max = 200) String venue,
        @NotNull Instant startsAt,
        @Positive int capacity) {}
