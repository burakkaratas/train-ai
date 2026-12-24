package com.reservation.backoffice.adapter.in.ui;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.RemoteError;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.notification.NotificationVariant;
import com.vaadin.flow.server.ErrorEvent;
import com.vaadin.flow.server.ErrorHandler;
import com.vaadin.flow.server.ServiceInitEvent;
import com.vaadin.flow.server.VaadinServiceInitListener;
import java.io.Serial;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Arayüzdeki hata (ADR-0089): ekranda bir bildirim, logda bir satır. Servisin reddi (rol, sahiplik, sürüm, kural)
 * servisin koduyla ve açıklamasıyla gösterilir: kararı servis verdi, backoffice yalnızca iletir. Başka her hata
 * "beklenmeyen hata" olarak görünür, ayrıntısı yalnızca logda (ADR-0016'daki 500 gibi).
 */
@Component
class ApiErrorHandler implements VaadinServiceInitListener {

    @Serial
    private static final long serialVersionUID = 1L;

    private static final Logger LOG = LoggerFactory.getLogger(ApiErrorHandler.class);

    @Override
    public void serviceInit(ServiceInitEvent event) {
        event.getSource().addSessionInitListener(session -> session.getSession().setErrorHandler(new Handler()));
    }

    /** Oturum başına; Vaadin oturumu serileştirebildiği için {@link java.io.Serializable}. */
    static final class Handler implements ErrorHandler {

        @Serial
        private static final long serialVersionUID = 1L;

        @Override
        public void error(ErrorEvent event) {
            String message = message(event.getThrowable());
            var notification = Notification.show(message, 8000, Notification.Position.TOP_CENTER);
            notification.addThemeVariants(NotificationVariant.LUMO_ERROR);
        }

        static String message(Throwable failure) {
            ApiCallException call = find(failure);
            if (call != null && call.remote() != null) {
                RemoteError remote = call.remote();
                LOG.info("Servis reddetti: {} {} {}", remote.service(), remote.status(), remote.errorCode());
                return remote.errorCode() + ": " + (remote.detail() == null ? "" : remote.detail());
            }
            if (call != null) {
                LOG.warn("Servise ulaşılamadı", failure);
                return call.code() + ": servise ulaşılamadı, biraz sonra yeniden deneyin";
            }
            LOG.error("Beklenmeyen hata", failure);
            return "Beklenmeyen hata";
        }

        private static @Nullable ApiCallException find(@Nullable Throwable failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof ApiCallException call) {
                    return call;
                }
            }
            return null;
        }
    }
}
