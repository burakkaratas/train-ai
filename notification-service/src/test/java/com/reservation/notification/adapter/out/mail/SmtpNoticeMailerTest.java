package com.reservation.notification.adapter.out.mail;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.notification.domain.Allocation;
import com.reservation.notification.domain.BookingNotice;
import com.reservation.notification.domain.CancellationReason;
import com.reservation.notification.domain.NoticeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** Metin türe, ayırma türüne ve dile göre; her tür ve dil için şablon var (ADR-0072). */
class SmtpNoticeMailerTest {

    private final List<SimpleMailMessage> sent = new ArrayList<>();
    private final SmtpNoticeMailer mailer = new SmtpNoticeMailer(
            new JavaMailSenderImpl() {
                @Override
                public void send(SimpleMailMessage... messages) {
                    sent.addAll(List.of(messages));
                }
            },
            new NotificationMailProperties("no-reply@reservation.test", ZoneId.of("Europe/Istanbul")));

    @Test
    void aTurkishCreatedNoticeForASection() {
        UUID event = UUID.randomUUID();
        mailer.send(notice(NoticeType.CREATED, new Allocation.Quantity(event, "SAHA"), "tr"), "ayse@reservation.test");

        SimpleMailMessage mail = sent.getFirst();
        assertThat(mail.getTo()).containsExactly("ayse@reservation.test");
        assertThat(mail.getFrom()).isEqualTo("no-reply@reservation.test");
        assertThat(mail.getSubject()).isEqualTo("Rezervasyonunuz alındı");
        assertThat(mail.getText())
                .contains("Etkinlik ve bölüm: " + event + " / SAHA")
                .contains("250,00")
                // 10:10 UTC, İstanbul'da 13:10.
                .contains("13:10");
    }

    @Test
    void anEnglishNoticeAndAnUnsupportedLanguageFallsBackToTurkish() {
        mailer.send(
                notice(NoticeType.EXPIRED, new Allocation.Range(UUID.randomUUID()), "en-GB"), "john@reservation.test");
        mailer.send(notice(NoticeType.EXPIRED, new Allocation.Range(UUID.randomUUID()), "de"), "x@reservation.test");

        assertThat(sent.get(0).getSubject()).isEqualTo("Your booking has expired");
        assertThat(sent.get(1).getSubject()).isEqualTo("Rezervasyonunuzun süresi doldu");
    }

    /** İptal e-postası nedeni cümle olarak taşır (ADR-0094); nedensiz bildirim genel cümleyi. */
    @Test
    void aCancellationNoticeNamesItsReason() {
        mailer.send(notice(NoticeType.CANCELLED, new Allocation.Range(UUID.randomUUID()), "tr"), "x@reservation.test");
        mailer.send(
                new BookingNotice(
                        UUID.randomUUID(),
                        NoticeType.CANCELLED,
                        UUID.randomUUID(),
                        new Allocation.Slot(UUID.randomUUID()),
                        new BigDecimal("250.00"),
                        Currency.getInstance("TRY"),
                        Instant.parse("2026-12-21T10:10:00Z"),
                        "x@reservation.test",
                        Locale.ENGLISH,
                        CancellationReason.CUSTOMER),
                "x@reservation.test");
        mailer.send(
                new BookingNotice(
                        UUID.randomUUID(),
                        NoticeType.CANCELLED,
                        UUID.randomUUID(),
                        new Allocation.Slot(UUID.randomUUID()),
                        new BigDecimal("250.00"),
                        Currency.getInstance("TRY"),
                        Instant.parse("2026-12-21T10:10:00Z"),
                        "x@reservation.test",
                        Locale.ENGLISH,
                        null),
                "x@reservation.test");

        assertThat(sent.get(0).getSubject()).isEqualTo("Rezervasyonunuz iptal edildi");
        assertThat(sent.get(0).getText())
                .contains("sağlayıcı etkinliği iptal etti.")
                .contains("250,00")
                .contains("iade edildi");
        assertThat(sent.get(1).getText()).contains("at your request.").contains("has been refunded");
        assertThat(sent.get(2).getText()).contains("the booking was cancelled.");
    }

    @ParameterizedTest
    @EnumSource(NoticeType.class)
    void everyTypeAndKindHasATextInBothLanguages(NoticeType type) {
        for (String language : List.of("tr", "en")) {
            for (Allocation allocation : List.of(
                    new Allocation.Slot(UUID.randomUUID()),
                    new Allocation.Quantity(UUID.randomUUID(), "A"),
                    new Allocation.Range(UUID.randomUUID()))) {
                mailer.send(notice(type, allocation, language), "x@reservation.test");
            }
        }
        assertThat(sent).hasSize(6).allSatisfy(mail -> {
            assertThat(mail.getSubject()).isNotBlank();
            assertThat(mail.getText()).doesNotContain("{");
        });
    }

    private static BookingNotice notice(NoticeType type, Allocation allocation, String locale) {
        return new BookingNotice(
                UUID.randomUUID(),
                type,
                UUID.randomUUID(),
                allocation,
                new BigDecimal("250.00"),
                Currency.getInstance("TRY"),
                Instant.parse("2026-12-21T10:10:00Z"),
                "x@reservation.test",
                Locale.forLanguageTag(locale),
                type == NoticeType.CANCELLED ? CancellationReason.EVENT_CANCELLED : null);
    }
}
