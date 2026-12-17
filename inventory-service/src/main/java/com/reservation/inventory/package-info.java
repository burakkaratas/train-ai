/**
 * inventory-service: etkinlik ve koltuk yönetimi.
 *
 * <p>YENİ (Spring Framework 7 / Boot 4): Null güvenliği için JSpecify standardı.
 * {@code @NullMarked} "bu paketteki her tip, aksi belirtilmedikçe null olamaz" demektir.
 * null olabilecek yerler açıkça {@code @Nullable} ile işaretlenir.
 * IntelliJ IDEA ve Kotlin derleyicisi bu anotasyonları doğrudan anlar.
 * NullAway gibi araçlarla derleme zamanında da denetlenebilir.
 */
@NullMarked
package com.reservation.inventory;

import org.jspecify.annotations.NullMarked;
