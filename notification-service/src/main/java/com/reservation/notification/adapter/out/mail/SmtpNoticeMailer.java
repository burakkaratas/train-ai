package com.reservation.notification.adapter.out.mail;

import com.reservation.notification.application.port.out.NoticeMailer;
import com.reservation.notification.domain.Allocation;
import com.reservation.notification.domain.BookingNotice;
import com.reservation.notification.domain.CancellationReason;
import com.reservation.notification.domain.MembershipNotice;
import com.reservation.notification.domain.Notice;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Currency;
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
 * <p>Rezervasyon gövdesinin argümanları: {@code {0}} rezervasyon, {@code {1}} tutar (dile göre biçimli), {@code {2}} ödemenin son anı
 * (dile ve {@code notification.mail.zone}'a göre), {@code {3}} ayrılan yer (etkinlik, bölüm ya da kaynak).
 *
 * <p>Üyelik (ADR-0106): anahtarlar {@code membership.<tür>.subject} ve {@code .body}; {@code {0}} üyelik, {@code {1}} plan,
 * {@code {2}} ücret, {@code {3}} dönem sonu, {@code {4}} ödemenin son anı.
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
    public void send(Notice notice, String to) {
        Locale locale = languageOf(notice.locale());
        Text text = switch (notice) {
            case BookingNotice booking ->
                new Text(
                        "notice." + booking.type() + ".subject",
                        "notice." + booking.type() + "." + kind(booking.allocation()) + ".body",
                        arguments(booking, locale));
            case MembershipNotice membership ->
                new Text(
                        "membership." + membership.type() + ".subject",
                        "membership." + membership.type() + ".body",
                        arguments(membership, locale));
        };
        var message = new SimpleMailMessage();
        message.setFrom(properties.from());
        message.setTo(to);
        message.setSubject(texts.getMessage(text.subject(), null, locale));
        message.setText(texts.getMessage(text.body(), text.arguments(), locale));
        sender.send(message);
    }

    /** Konunun ve gövdenin anahtarı, gövdenin argümanları. */
    @SuppressWarnings("ArrayRecordComponent") // MessageSource dizi ister; kayıt karşılaştırılmaz.
    private record Text(String subject, String body, Object[] arguments) {}

    private Object[] arguments(MembershipNotice notice, Locale locale) {
        DateTimeFormatter time = time(locale);
        return new Object[] {
            notice.membershipId().toString(),
            notice.planName(),
            money(notice.amount(), notice.currency(), locale),
            time.format(notice.validUntil()),
            time.format(notice.payBy())
        };
    }

    private static String money(BigDecimal amount, Currency currency, Locale locale) {
        NumberFormat money = NumberFormat.getCurrencyInstance(locale);
        money.setCurrency(currency);
        return money.format(amount);
    }

    private DateTimeFormatter time(Locale locale) {
        return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .withLocale(locale)
                .withZone(properties.zone());
    }

    private Object[] arguments(BookingNotice notice, Locale locale) {
        CancellationReason reason = notice.cancellation();
        return new Object[] {
            notice.bookingId().toString(),
            money(notice.amount(), notice.currency(), locale),
            time(locale).format(notice.expiresAt()),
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
