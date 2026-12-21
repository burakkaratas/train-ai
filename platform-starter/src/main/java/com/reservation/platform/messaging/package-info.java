/**
 * Olaylar (ADR-0072): Kafka, Avro ve Apicurio Registry. Servis istemci adını verir ({@code reservation.kafka.client-id});
 * bağlantı, serializer'lar, tüketici grubu, hata işleyici (bloklayan yeniden deneme, sonra {@code <topic>.DLT}) buradan
 * gelir. Kafka kullanmayan proje bu ayarı vermez; ona hiçbir şey eklenmez.
 */
@NullMarked
package com.reservation.platform.messaging;

import org.jspecify.annotations.NullMarked;
