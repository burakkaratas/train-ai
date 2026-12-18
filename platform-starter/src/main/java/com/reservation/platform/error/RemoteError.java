package com.reservation.platform.error;

import java.io.Serializable;
import org.jspecify.annotations.Nullable;

/**
 * Çağrılan servisin hata yanıtı (ADR-0041): {@link ApiCallException} onu taşır. Karşı servisin {@code ProblemDetail}'ındaki
 * kod korunur; çağıran servis onu kendi kararına çevirir ("slot tutulmuş" → kendi 409'u).
 *
 * @param service HTTP Interface grubunun adı ({@code inventory})
 * @param status karşı servisin HTTP durumu
 * @param errorCode karşı servisin hata kodu ({@code INV-BUS-0011}); gövde ProblemDetail değilse yok
 * @param detail karşı servisin açıklaması; yalnızca log için, kullanıcıya gitmez
 */
public record RemoteError(
        String service,
        int status,
        @Nullable String errorCode,
        @Nullable String detail) implements Serializable {

    @Override
    public String toString() {
        return service + " answered " + status + (errorCode == null ? "" : " " + errorCode)
                + (detail == null ? "" : ": " + detail);
    }
}
