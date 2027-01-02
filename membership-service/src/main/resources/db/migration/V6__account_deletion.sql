-- step-15.8 (ADR-0108): hesap silme istekleri.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V7__...).
--
-- Satır silme bitince de kalır: silmenin yapıldığının kaydıdır ve süresi dolmamış token'la yeni üyelik açılmasını önler.
-- Kişisel veri taşımaz: Keycloak kullanıcısı silinince kimlik bir kişiye bağlanamaz.
create table account_deletion (
    -- Keycloak'taki kullanıcı (token'daki sub).
    customer_id     uuid        primary key,
    requested_at    timestamptz not null,
    -- Zamanlanmış işin bu isteğe bakacağı an; silme bitince yok.
    next_attempt_at timestamptz,
    completed_at    timestamptz,
    constraint account_deletion_state_check check ((next_attempt_at is null) = (completed_at is not null))
);

-- Bekleyen istekler (AccountDeletionJob).
create index account_deletion_due_idx on account_deletion (next_attempt_at) where next_attempt_at is not null;
