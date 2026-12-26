package com.reservation.webbff.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.Serial;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.DefaultCsrfToken;

/** Belirteç isteğe konduysa çözülür (çerez yazılsın diye), konmadıysa zincir yine akar. */
class CsrfCookieFilterTest {

    private final CsrfCookieFilter filter = new CsrfCookieFilter();

    @Test
    void resolvesTheDeferredTokenSoTheCookieIsWritten() throws Exception {
        var reads = new AtomicInteger();
        CsrfToken token = new CountingToken(reads);
        var request = new MockHttpServletRequest("GET", "/");
        request.setAttribute(CsrfToken.class.getName(), token);
        var chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(reads).hasValue(1);
        assertThat(chain.getRequest()).isSameAs(request);
    }

    @Test
    void passesThroughWhenThereIsNoToken() throws Exception {
        var request = new MockHttpServletRequest("GET", "/actuator/health");
        var chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isSameAs(request);
    }

    /** {@code getToken()} çağrısını sayan belirteç; gerçek {@code DefaultCsrfToken} sayamaz. */
    private static final class CountingToken implements CsrfToken {

        @Serial
        private static final long serialVersionUID = 1L;

        private final CsrfToken delegate = new DefaultCsrfToken("X-XSRF-TOKEN", "_csrf", "t1");
        private final AtomicInteger reads;

        CountingToken(AtomicInteger reads) {
            this.reads = reads;
        }

        @Override
        public String getHeaderName() {
            return delegate.getHeaderName();
        }

        @Override
        public String getParameterName() {
            return delegate.getParameterName();
        }

        @Override
        public String getToken() {
            reads.incrementAndGet();
            return delegate.getToken();
        }
    }
}
