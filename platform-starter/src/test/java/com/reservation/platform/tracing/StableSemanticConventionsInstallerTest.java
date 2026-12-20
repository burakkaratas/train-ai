package com.reservation.platform.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Veritabanı sözleşmesi kararlı adlarla (ADR-0061). Span özniteliklerinin kendisi her veri servisinin
 * {@code TracingIT}'inde görülür ({@code db.system.name}); burada yalnızca ayarın yazılması ve dışarıdan verilenin
 * korunması.
 */
class StableSemanticConventionsInstallerTest {

    private String previous;

    @BeforeEach
    void remember() {
        previous = System.getProperty(StableSemanticConventionsInstaller.PROPERTY);
        System.clearProperty(StableSemanticConventionsInstaller.PROPERTY);
    }

    @AfterEach
    void restore() {
        if (previous == null) {
            System.clearProperty(StableSemanticConventionsInstaller.PROPERTY);
        } else {
            System.setProperty(StableSemanticConventionsInstaller.PROPERTY, previous);
        }
    }

    @Test
    void theDatabaseConventionIsStable() {
        StableSemanticConventionsInstaller.install();

        assertThat(System.getProperty(StableSemanticConventionsInstaller.PROPERTY))
                .isEqualTo(StableSemanticConventionsInstaller.DATABASE);
    }

    @Test
    void anExplicitChoiceIsKept() {
        System.setProperty(StableSemanticConventionsInstaller.PROPERTY, "database/dup");

        StableSemanticConventionsInstaller.install();

        assertThat(System.getProperty(StableSemanticConventionsInstaller.PROPERTY))
                .isEqualTo("database/dup");
    }
}
