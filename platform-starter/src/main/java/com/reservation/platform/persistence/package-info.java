/**
 * Veritabanı bağlantısı (ADR-0022): PostgreSQL, tek veritabanı, servis başına rol ve şema. Servis şemasının adını
 * verir ({@code reservation.persistence.schema}), bağlantı ayarları buradan gelir. Veritabanı olmayan proje (gateway) bu
 * ayarı vermez; ona hiçbir şey eklenmez.
 */
@NullMarked
package com.reservation.platform.persistence;

import org.jspecify.annotations.NullMarked;
