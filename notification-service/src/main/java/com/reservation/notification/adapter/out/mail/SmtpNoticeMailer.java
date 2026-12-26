package com.reservation.notification.adapter.out.mail;

import com.reservation.notification.application.port.out.NoticeMailer;
import com.reservation.notification.domain.Allocation;
import com.reservation.notification.domain.BookingNotice;
import com.reservation.notification.domain.CancellationReason;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Bildirim e-postası (ADR-0072): düz metin, SMTP. Metin {@code notifications/messages_<dil>.properties}'ten: konu
 * bildirimin türüne ({@code notice.CREATED.subject}), gövde türe ve ayırma türüne göre
 * ({@code notice.CREATED.SLOT.body}). Desteklenmeyen dil Türkçe olur (Keycloak'ın varsayılanı, ADR-0034).
 *
 * <p>Gövdenin argümanları: {@code {0}} rezervasyon, {@code {1}} tutar (dile göre biçimli), {@code {2}} ödemenin son anı
 * (dile ve {@code notification.mail.zone}'a göre), {@code {3}} ayrılan yer (etkinlik, bölüm ya da kaynak).
 */
@Component
@EnableConfigurationProperties(NotificationMailProperties.class)
class SmtpNoticeMailer implements NoticeMailer {

    static final Set<Locale> SUPPORTED = Set.of(Locale.forLanguageTag("tr"), Locale.ENGLISH);
    static final Locale DEFAULT = Locale.forLanguageTag("tr");

    private final JavaMailSender sender;
    private final NotificationMailProperties properties;
    private final ResourceBundleMessageSource texts = new ResourceBundleMessageSource();

    SmtpNoticeMailer(JavaMailSender sender, NotificationMailProperties properties) {
        this.sender = sender;
        this.properties = properties;
        texts.setBasename("notifications/messages");
        texts.setDefaultEncoding("UTF-8");
        texts.setFallbackToSystemLocale(false);
    }

    @Override
    public void send(BookingNotice notice, String to) {
        Locale locale = languageOf(notice.locale());
        var message = new SimpleMailMessage();
        message.setFrom(properties.from());
        message.setTo(to);
        message.setSubject(texts.getMessage("notice." + notice.type() + ".subject", null, locale));
        message.setText(texts.getMessage(
                "notice." + notice.type() + "." + kind(notice.allocation()) + ".body",
                arguments(notice, locale),
                locale));
        sender.send(message);
    }

    private Object[] arguments(BookingNotice notice, Locale locale) {
        NumberFormat money = NumberFormat.getCurrencyInstance(locale);
        money.setCurrency(notice.currency());
        DateTimeFormatter time = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .withLocale(locale)
                .withZone(properties.zone());
        CancellationReason reason = notice.cancellation();
        return new Object[] {
            notice.bookingId().toString(),
            money.format(notice.amount()),
            time.format(notice.expiresAt()),
            place(notice.allocation()),
            // İptalin nedeni cümle olarak ({4}); nedensiz bildirimde genel cümle (ADR-0094).
            texts.getMessage("cancellation." + (reason == null ? "UNKNOWN" : reason.name()), null, locale)
        };
    }

    static Locale languageOf(Locale requested) {
        Locale language = Locale.forLanguageTag(requested.getLanguage());
        return SUPPORTED.contains(language) ? language : DEFAULT;
    }

    private static String kind(Allocation allocation) {
        return switch (allocation) {
            case Allocation.Slot _ -> "SLOT";
            case Allocation.Quantity _ -> "QUANTITY";
            case Allocation.Range _ -> "RANGE";
        };
    }

    private static String place(Allocation allocation) {
        return switch (allocation) {
            case Allocation.Slot slot -> slot.eventId().toString();
            case Allocation.Quantity quantity -> quantity.eventId() + " / " + quantity.section();
            case Allocation.Range range -> range.resourceId().toString();
        };
    }
}
