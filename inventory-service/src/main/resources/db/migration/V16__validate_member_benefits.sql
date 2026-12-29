-- V15'in kısıtlarını doğrular: ayrı işlemde, yazmaları durdurmayan kilitle.
alter table event validate constraint event_sale_opens_before_start;
alter table resource validate constraint resource_rental_horizon;
