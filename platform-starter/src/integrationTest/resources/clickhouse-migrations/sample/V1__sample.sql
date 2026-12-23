-- ReservationClickHouseAutoConfiguration'ın IT'si: göçler klasörden okunur ve açılışta uygulanır.
CREATE TABLE IF NOT EXISTS sample (id UInt32) ENGINE = MergeTree ORDER BY id;
