/**
 * Giden adapter (ADR-0010, ADR-0024): {@code EventRepository} çıkış portunun PostgreSQL gerçekleştirimi, JPA
 * (Hibernate 7) ve Spring Data JPA ile.
 *
 * <ul>
 *   <li>{@code EventEntity}: tablonun Java karşılığı. Domain'deki {@code Event} değildir; JPA'nın istediği değişken,
 *       argümansız kurucusu olan bir sınıftır. Domain record'u değişmez kalır.
 *   <li>{@code EventJpaRepository}: Spring Data'nın gerçekleştirdiği arayüz (sorgular).
 *   <li>{@code JpaEventRepository}: portu gerçekleştirir, domain ile entity arasında çevirir.
 * </ul>
 *
 * <p>JPA bu paketin dışına çıkmaz: ArchUnit {@code jakarta.persistence}, {@code org.hibernate} ve
 * {@code org.springframework.data} kullanımını başka pakette yasaklar. Uygulama ve domain, verinin nerede durduğunu
 * bilmez.
 */
@NullMarked
package com.reservation.inventory.adapter.out.persistence;

import org.jspecify.annotations.NullMarked;
