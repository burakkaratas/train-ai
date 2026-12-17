/**
 * Hata mesajlarını deploy etmeden değiştirmek (ADR-0026): yönetici API'si
 * ({@code /api/v1/admin/error-messages}), veritabanı olan her serviste. Değişiklik {@code error_message} tablosuna
 * yazılır; katalog ({@code DatabaseErrorCatalog}) onu dosyadaki mesajın önünde okur.
 */
@NullMarked
package com.reservation.platform.error.admin;

import org.jspecify.annotations.NullMarked;
