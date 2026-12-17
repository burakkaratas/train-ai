package com.reservation.platform.error.admin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * {@code PUT /api/v1/admin/error-messages/{code}/{locale}} gövdesi. Bean Validation boşluğu ve uzunluğu denetler (tablodaki
 * sınırla aynı); MessageFormat biçimi ve parametre sayısı {@link ErrorMessageAdministration}'da.
 *
 * @param message Java {@code MessageFormat}: {@code {0}}, {@code {1}}; kesme işareti iki kez yazılır
 */
record ErrorMessageRequest(@NotBlank @Size(max = 1000) String message) {}
