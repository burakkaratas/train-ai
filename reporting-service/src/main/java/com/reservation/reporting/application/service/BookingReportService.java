package com.reservation.reporting.application.service;

import com.reservation.reporting.application.port.in.BookingReports;
import com.reservation.reporting.application.port.out.BookingReadModel;
import com.reservation.reporting.application.port.out.ReportCache;
import com.reservation.reporting.domain.BookingCursor;
import com.reservation.reporting.domain.BookingPage;
import com.reservation.reporting.domain.BookingQuery;
import com.reservation.reporting.domain.BookingRow;
import com.reservation.reporting.domain.ReportScope;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Rezervasyon listesi. Okuma modelinden bir fazla satır ister: fazlası geldiyse sonraki sayfa var, imleci sayfanın son
 * satırından. Böylece son sayfa boş bir sayfayla değil, {@code next = null} ile biter. Sayfanın sınırını
 * ({@code 1-MAX_SIZE}) web adaptörü denetler (Bean Validation). Sayfa önbellekten (ADR-0085): anahtar süzgeç, imleç ve
 * boy.
 */
@Service
class BookingReportService implements BookingReports {

    private final BookingReadModel readModel;
    private final ReportCache cache;

    BookingReportService(BookingReadModel readModel, ReportCache cache) {
        this.readModel = readModel;
        this.cache = cache;
    }

    @Override
    public BookingPage bookings(ReportScope scope, BookingQuery query, @Nullable BookingCursor after, int size) {
        Map<String, @Nullable Object> parameters = new HashMap<>();
        parameters.put("from", query.period().from());
        parameters.put("to", query.period().to());
        parameters.put("status", query.status());
        parameters.put("after", after == null ? null : after.encode());
        parameters.put("size", size);
        return cache.get(scope, "bookings", parameters, BookingPage.class, () -> page(scope, query, after, size));
    }

    private BookingPage page(ReportScope scope, BookingQuery query, @Nullable BookingCursor after, int size) {
        BookingReadModel.Slice slice = readModel.bookings(scope, query, after, size + 1);
        List<BookingRow> rows = slice.rows();
        if (rows.size() <= size) {
            return new BookingPage(rows, null, slice.asOf());
        }
        List<BookingRow> page = rows.subList(0, size);
        return new BookingPage(page, page.getLast().cursor(), slice.asOf());
    }
}
